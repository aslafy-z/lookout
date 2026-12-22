package casa.nerds.lookout.oidc

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.Words
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The redirect of the authorization code flow, received as kubelogin does: on a loopback port
 * of the phone, `http://localhost:<port>`, which a client registered for kubelogin accepts. The
 * browser that arrives with the answer is sent on to [returnTo], which brings the app back.
 */
class LoopbackRedirect private constructor(private val socket: ServerSocket, private val returnTo: String) : Closeable {

  val uri: String = "http://localhost:${socket.localPort}"

  /** Waits for the answer to [request]; any other visit gets a 404 or a 400. Closing this ends the wait with an [IOException]. */
  suspend fun await(request: AuthRequest): AuthAnswer = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { close() }
    thread(name = "oidc-redirect", isDaemon = true) {
      try {
        cont.resume(serve(request))
      } catch (e: IOException) {
        if (cont.isActive) cont.resumeWithException(e)
      }
    }
  }

  private fun serve(request: AuthRequest): AuthAnswer {
    while (true) {
      socket.accept().use { client ->
        client.soTimeout = READ_TIMEOUT
        val target = runCatching { requestTarget(client) }.getOrNull()
        val query = target?.takeIf { it.substringBefore('?') == "/" }?.substringAfter('?', "")
        // Any app or page of the device can visit: a query that does not decode is no answer.
        val answer = query?.takeIf { it.isNotEmpty() }?.let { runCatching { AuthCode.answer(it, request) }.getOrNull() }
        when {
          query.isNullOrEmpty() -> respond(client, "404 Not Found", null)
          // A visit with another state is not the answer awaited: the wait goes on.
          answer == null || answer is AuthAnswer.Refused && !query.contains("state=" + AuthCode.enc(request.state)) -> respond(client, "400 Bad Request", null)
          else -> {
            respond(client, "302 Found", returnTo)
            return answer
          }
        }
      }
    }
  }

  /** The target of the request line, `GET /?code=... HTTP/1.1`. */
  private fun requestTarget(client: Socket): String? {
    val line = StringBuilder()
    val input = client.getInputStream()
    while (line.length < MAX_LINE) {
      val b = input.read()
      if (b < 0 || b == '\n'.code) break
      line.append(b.toChar())
    }
    val parts = line.toString().trim().split(' ')
    return parts.getOrNull(1)?.takeIf { parts[0] == "GET" }
  }

  private fun respond(client: Socket, status: String, location: String?) {
    val body = if (location != null) "<!doctype html><title>Lookout</title><p>${Words.say(txt(R.string.oidc_page_signed_in))} <a href=\"$location\">${Words.say(txt(R.string.oidc_page_return))}</a>.</p>" else ""
    val head = buildString {
      append("HTTP/1.1 $status\r\n")
      if (location != null) append("Location: $location\r\n")
      append("Content-Type: text/html; charset=utf-8\r\nContent-Length: ${body.length}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")
    }
    val _ = runCatching {
      client.getOutputStream().apply {
        write((head + body).toByteArray())
        flush()
      }
    }
  }

  override fun close() {
    val _ = runCatching { socket.close() }
  }

  companion object {
    private const val READ_TIMEOUT = 5_000
    private const val MAX_LINE = 8_192

    /** Listens on the first of [ports] that is free, on the loopback interface only. */
    fun open(ports: List<Int>, returnTo: String): LoopbackRedirect {
      var last: IOException? = null
      for (port in ports) {
        try {
          return LoopbackRedirect(ServerSocket(port, 4, InetAddress.getByName("127.0.0.1")), returnTo)
        } catch (e: IOException) {
          last = e
        }
      }
      throw TxtIOException(txt(R.string.oidc_no_free_port, ports.joinToString()), last)
    }
  }
}
