package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Words
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** Where one forwarded connection delivers what the pod sends. Called on the WebSocket's reader thread, in order. */
interface TunnelSink {
  /** The API server upgraded the request: what is sent reaches the node. */
  fun opened() {}

  /** The API server, or the node behind it, refused the tunnel with the HTTP status [code]; [closed] follows with its words. */
  fun refused(code: Int) {}

  /** Bytes from the pod's port. Returning late holds back the next ones; an IOException ends the tunnel. */
  fun data(bytes: ByteArray)

  /** The tunnel is over, called once: [problem] says why when neither end closed it. */
  fun closed(problem: String?)
}

/** One connection to a port of a pod, through the API server. */
class PortTunnel internal constructor(private val socket: WebSocket) {
  private val over = AtomicBoolean()

  /** Whether [cancel] ended the tunnel: what the socket reports after that is no problem to tell. */
  @Volatile
  internal var cancelled = false
    private set

  /**
   * Sends [bytes] to the pod's port, waiting while more than [MAX_QUEUED] bytes are still to
   * leave the phone. False when the tunnel is over.
   */
  fun send(bytes: ByteArray): Boolean {
    while (socket.queueSize() > MAX_QUEUED) {
      if (over.get()) return false
      Thread.sleep(WAIT_MS)
    }
    return !over.get() && socket.send(PortForwardChannel.frame(0, bytes).toByteString())
  }

  /** Ends the tunnel once what was sent has left; what the pod still sends until then is delivered. */
  fun close() {
    socket.close(1000, null)
  }

  /** Drops the tunnel now. */
  fun cancel() {
    cancelled = true
    over.set(true)
    socket.cancel()
  }

  internal fun ended() = over.set(true)

  private companion object {
    const val MAX_QUEUED = 1L shl 20
    const val WAIT_MS = 5L
  }
}

/**
 * Connections to ports of pods, over the WebSocket the API server upgrades a portforward
 * request to. Each tunnel is one connection: the node dials the port when the tunnel opens.
 */
class KubePortForward(private val server: String, http: OkHttpClient) {

  // A forwarded connection may stay silent for long; pings tell a dead link from a quiet one.
  private val sockets: OkHttpClient = KubeTls.sockets(http, PING_SECONDS)

  /**
   * Opens a connection to [port] of [pod]. What is sent before the upgrade is done waits for
   * it; a refused upgrade ends the tunnel with the API server's answer.
   */
  fun open(namespace: String, pod: String, port: Int, sink: TunnelSink): PortTunnel {
    val request = Request.Builder().url(ApiPath.url(server, PortForwardChannel.path(namespace, pod, listOf(port)))).header("Sec-WebSocket-Protocol", PortForwardChannel.PROTOCOL).build()
    val listener = Listener(port, sink)
    return PortTunnel(sockets.newWebSocket(request, listener)).also { listener.tunnel = it }
  }

  private class Listener(port: Int, private val sink: TunnelSink) : WebSocketListener() {
    @Volatile var tunnel: PortTunnel? = null
    private val reader = PortForwardReader(port)
    private val told = AtomicBoolean()

    private fun end(problem: String?) {
      tunnel?.ended()
      if (told.compareAndSet(false, true)) sink.closed(problem.takeUnless { tunnel?.cancelled == true })
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
      val chosen = response.header("Sec-WebSocket-Protocol")
      if (chosen != PortForwardChannel.PROTOCOL) {
        end(Words.say(txt(R.string.forward_protocol, chosen?.let(::raw) ?: txt(R.string.forward_protocol_none))))
        webSocket.cancel()
        return
      }
      sink.opened()
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
      when (val frame = reader.read(bytes.toByteArray())) {
        is ForwardFrame.Data ->
          try {
            sink.data(frame.bytes)
          } catch (e: IOException) {
            end(null)
            webSocket.cancel()
          }
        is ForwardFrame.Error -> {
          end(Words.say(frame.message))
          webSocket.close(1000, null)
        }
        null -> Unit
      }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
      webSocket.close(1000, null)
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = end(null)

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
      if (response != null && response.code != 101) sink.refused(response.code)
      end(if (response != null && response.code != 101) KubeletWay.told(KubeApiException.from(response).message) else listOfNotNull(Words.say(txt(R.string.forward_dropped)), t.message).joinToString(": "))
    }
  }

  private companion object {
    const val PING_SECONDS = 20L
  }
}
