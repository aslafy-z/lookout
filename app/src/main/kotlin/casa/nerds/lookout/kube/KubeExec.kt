package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.TxtIOException
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** What a command run in a container sends back. */
sealed interface ExecEvent {
  class Output(val stderr: Boolean, val bytes: ByteArray) : ExecEvent

  /** The last event of a command that ran to its end. */
  data class Exit(val status: ExecStatus) : ExecEvent
}

/** Whether the credentials in use may open a shell, and what the API server said about it. */
data class ExecAccess(val allowed: Boolean, val reason: String?)

/**
 * Commands run inside containers, over the WebSocket the API server upgrades an exec request
 * to. Nothing here is a dry run: what a command does in the container, it does.
 */
class KubeExec(private val server: String, private val http: OkHttpClient) {

  // A command may stay silent for as long as it runs; pings tell a dead link from a quiet one.
  private val sockets: OkHttpClient = KubeTls.sockets(http, PING_SECONDS)

  /**
   * Runs [argv] in [container] without a terminal or stdin. The flow ends after [ExecEvent.Exit];
   * it fails with the API server's answer when the upgrade is refused, and with an IOException
   * when the connection drops first. Cancelling it closes the socket; the command itself is not
   * signalled and may run on in the container.
   */
  fun run(namespace: String, pod: String, container: String, argv: List<String>): Flow<ExecEvent> = callbackFlow {
    val socket = sockets.newWebSocket(request(path(namespace, pod, container, argv)), listener())
    awaitClose { socket.cancel() }
  }

  /**
   * [argv] in [container] with a terminal and stdin, as `kubectl exec -it` runs it. Nothing is
   * sent before its [ExecTty.events] are collected.
   */
  fun tty(namespace: String, pod: String, container: String, argv: List<String>): ExecTty = ExecTty(sockets, request(path(namespace, pod, container, argv, tty = true)))

  private fun request(path: String): Request = Request.Builder().url(ApiPath.url(server, path)).header("Sec-WebSocket-Protocol", ExecChannel.PROTOCOLS.joinToString(", ")).build()

  /** Asks the API server whether these credentials may `create pods/exec` in [namespace], which a WebSocket exec needs from Kubernetes 1.35 on. */
  suspend fun mayExec(namespace: String): ExecAccess =
    withContext(Dispatchers.IO) {
      val review = buildJsonObject {
        put("apiVersion", "authorization.k8s.io/v1")
        put("kind", "SelfSubjectAccessReview")
        putJsonObject("spec") {
          putJsonObject("resourceAttributes") {
            put("namespace", namespace)
            put("verb", "create")
            put("resource", "pods")
            put("subresource", "exec")
          }
        }
      }
      val request =
        Request.Builder()
          .url(ApiPath.url(server, "/apis/authorization.k8s.io/v1/selfsubjectaccessreviews"))
          .header("Accept", "application/json")
          .post(review.toString().toRequestBody("application/json".toMediaType()))
          .build()
      http.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        val status = KubeClient.json.decodeFromString(AccessReview.serializer(), response.body.string()).status
        ExecAccess(status.allowed, status.reason?.takeIf { it.isNotBlank() })
      }
    }

  companion object {
    private const val PING_SECONDS = 20L

    /**
     * The exec request of [argv], one `command=` per argument: with stdout and stderr and no
     * stdin, or with [tty] a terminal and stdin, where the terminal carries stderr as well.
     */
    fun path(namespace: String, pod: String, container: String, argv: List<String>, tty: Boolean = false): String = buildString {
      append("/api/v1/namespaces/${enc(namespace)}/pods/${enc(pod)}/exec?container=${enc(container)}")
      argv.forEach { append("&command=").append(enc(it)) }
      append(if (tty) "&stdin=true&stdout=true&tty=true" else "&stdout=true&stderr=true")
    }

    // URLEncoder writes a space as "+", which a path segment would keep as a plus sign.
    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
  }
}

/**
 * What an exec WebSocket does with the API server's messages, whatever the command: output goes
 * to the flow, the status ends it, and a refused upgrade or a lost connection fails it.
 * [onOpen] gets the socket once the server chose a protocol Lookout speaks, and [onEnd] is
 * called when the command or the connection is over: nothing more can be sent.
 */
private fun ProducerScope<ExecEvent>.listener(onEnd: () -> Unit = {}, onOpen: (socket: WebSocket, protocol: String) -> Unit = { _, _ -> }) =
  object : WebSocketListener() {
    override fun onOpen(webSocket: WebSocket, response: Response) {
      val chosen = response.header("Sec-WebSocket-Protocol")
      if (chosen == null || chosen !in ExecChannel.PROTOCOLS) {
        close(TxtIOException(chosen?.let { txt(R.string.exec_protocol_unknown, it) } ?: txt(R.string.exec_protocol_none)))
      } else {
        onOpen(webSocket, chosen)
      }
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
      val (channel, data) = ExecChannel.unframe(bytes.toByteArray()) ?: return
      when (channel) {
        ExecChannel.STDOUT -> if (data.isNotEmpty()) trySendBlocking(ExecEvent.Output(stderr = false, data))
        ExecChannel.STDERR -> if (data.isNotEmpty()) trySendBlocking(ExecEvent.Output(stderr = true, data))
        ExecChannel.ERROR -> {
          onEnd()
          trySendBlocking(ExecEvent.Exit(ExecChannel.parseStatus(data.decodeToString())))
          close()
        }
      }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
      onEnd()
      webSocket.close(1000, null)
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
      close(TxtIOException(txt(R.string.exec_closed_early)))
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
      onEnd()
      close(if (response != null && response.code != 101) KubeApiException.from(response) else TxtIOException(txt(R.string.exec_connection_dropped) + t.message?.let { ": $it" }.orEmpty(), t))
    }
  }

/**
 * A command running in a terminal of its own, as a terminal session drives it: its output and
 * its end, what is typed, the size of the screen, and the hang-up.
 */
interface Tty {
  /** What the terminal prints, then how the command ended; collected once. Collecting connects. */
  val events: Flow<ExecEvent>

  /** Sends [bytes] to the command's stdin; false when no connection is open to take them. */
  fun write(bytes: ByteArray): Boolean

  /** Tells the command its terminal is [columns] wide and [rows] high, now or once connected. */
  fun resize(columns: Int, rows: Int)

  /** Ends a command that still runs, as closing a terminal window would. */
  suspend fun hangUp()
}

/**
 * A command running in a terminal of its own inside a container. What is written goes to its
 * stdin, and the terminal's size follows [resize]. Nothing here is a dry run.
 */
class ExecTty internal constructor(private val sockets: OkHttpClient, private val request: Request) : Tty {
  private val lock = Any()
  private var socket: WebSocket? = null
  private var closesStdin = false
  private var opened = false
  private var size: Pair<Int, Int>? = null

  /**
   * What the terminal prints, then how the command ended; collected once. Collecting connects,
   * and the size last given to [resize] is sent first. The flow fails as [KubeExec.run] does.
   * Cancelling it closes stdin where the protocol has a message for that
   * (`v5.channel.k8s.io`), then the socket. Neither ends a shell that has a terminal: [hangUp]
   * first for that. A connection that is not open yet is dropped, so that no shell starts for
   * nobody.
   */
  override val events: Flow<ExecEvent> = callbackFlow {
    val connection =
      sockets.newWebSocket(
        request,
        listener(onEnd = { synchronized(lock) { socket = null } }) { webSocket, protocol ->
          synchronized(lock) {
            socket = webSocket
            opened = true
            closesStdin = protocol == ExecChannel.V5
            size?.let { (columns, rows) -> webSocket.send(ExecChannel.resize(columns, rows).toByteString()) }
          }
        },
      )
    awaitClose {
      val wasOpen =
        synchronized(lock) {
          if (closesStdin) socket?.send(ExecChannel.close(ExecChannel.STDIN).toByteString())
          socket = null
          opened
        }
      if (wasOpen) connection.close(1000, null) else connection.cancel()
    }
  }

  override fun write(bytes: ByteArray): Boolean = synchronized(lock) { socket?.send(ExecChannel.frame(ExecChannel.STDIN, bytes).toByteString()) ?: false }

  override fun resize(columns: Int, rows: Int) {
    synchronized(lock) {
      if (size == columns to rows) return
      size = columns to rows
      socket?.send(ExecChannel.resize(columns, rows).toByteString())
    }
  }

  /**
   * Ends a command that still runs the way closing a terminal window would, as far as stdin
   * can say it: Ctrl-C for the program in the foreground, then Ctrl-D for the shell under it
   * once that shell is back at its prompt. Closing the socket alone leaves a shell with a
   * terminal running in its container. A program that takes neither key, an editor for one,
   * stays there all the same. Returns once both keys had time to arrive; at once when no
   * connection is open.
   */
  override suspend fun hangUp() {
    if (!write(byteArrayOf(CTRL_C))) return
    delay(HANG_UP_PAUSE_MS)
    write(byteArrayOf(CTRL_D))
    delay(HANG_UP_PAUSE_MS)
  }

  private companion object {
    const val CTRL_C: Byte = 0x03
    const val CTRL_D: Byte = 0x04

    /** The time a shell gets to take its terminal back after Ctrl-C, and the socket to carry Ctrl-D before it closes. */
    const val HANG_UP_PAUSE_MS = 200L
  }
}

@Serializable internal data class AccessReview(val status: AccessReviewStatus = AccessReviewStatus())

@Serializable internal data class AccessReviewStatus(val allowed: Boolean = false, val reason: String? = null)
