package casa.nerds.lookout.kube

import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.R
import java.net.URLEncoder

/** What one message of a port-forward WebSocket carries, once its framing is read. */
sealed interface ForwardFrame {
  /** Bytes the pod's port sent. */
  class Data(val bytes: ByteArray) : ForwardFrame

  /** Why the forward to the port failed, in the words of the node (nothing listens there, say). */
  data class Error(val message: Txt) : ForwardFrame
}

/**
 * The framing of a port-forward over `v4.channel.k8s.io`: binary WebSocket messages whose first
 * byte names the channel. The ports asked for in the request each get two channels, in the
 * order asked: data on `2 * index`, errors on `2 * index + 1`. On each channel the node first
 * sends the port number, two bytes, low byte first; what follows is the stream itself. One
 * WebSocket carries one connection to each port, so Lookout opens one per connection it relays.
 */
object PortForwardChannel {
  const val PROTOCOL = ExecChannel.V4

  /** The bytes of the port number that open a channel. */
  const val HEADER_BYTES = 2

  fun dataChannel(index: Int): Int = 2 * index

  fun errorChannel(index: Int): Int = 2 * index + 1

  /** The request that forwards [ports] of [pod], each in a `ports=` of its own. */
  fun path(namespace: String, pod: String, ports: List<Int>): String =
    "/api/v1/namespaces/${enc(namespace)}/pods/${enc(pod)}/portforward?" + ports.joinToString("&") { "ports=$it" }

  /** A message with [data] for the port at [index] of the request. */
  fun frame(index: Int, data: ByteArray): ByteArray = ExecChannel.frame(dataChannel(index), data)

  /** The message that opens [channel] for [port], as the node sends it. */
  fun header(channel: Int, port: Int): ByteArray = byteArrayOf(channel.toByte(), (port and 0xff).toByte(), (port shr 8 and 0xff).toByte())

  // URLEncoder writes a space as "+", which a path segment would keep as a plus sign.
  private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

/**
 * Reads the messages of a WebSocket that forwards the one [port]: drops the port number that
 * opens each of its two channels, wherever the message boundaries fall, and tells data from
 * errors. Not safe for use from several threads.
 */
class PortForwardReader(private val port: Int) {
  private val headers = arrayOf(ArrayList<Byte>(PortForwardChannel.HEADER_BYTES), ArrayList(PortForwardChannel.HEADER_BYTES))

  /** What [message] carries, or null when it carries nothing to pass on: a port number, an empty message, a channel of another port. */
  fun read(message: ByteArray): ForwardFrame? {
    val (channel, payload) = ExecChannel.unframe(message) ?: return null
    if (channel != PortForwardChannel.dataChannel(0) && channel != PortForwardChannel.errorChannel(0)) return null
    val header = headers[channel]
    var from = 0
    while (header.size < PortForwardChannel.HEADER_BYTES && from < payload.size) header += payload[from++]
    if (header.size < PortForwardChannel.HEADER_BYTES) return null
    val named = (header[0].toInt() and 0xff) or ((header[1].toInt() and 0xff) shl 8)
    if (named != port) return ForwardFrame.Error(txt(R.string.forward_wrong_port, named, port))
    if (from == payload.size) return null
    val rest = payload.copyOfRange(from, payload.size)
    return if (channel == PortForwardChannel.dataChannel(0)) ForwardFrame.Data(rest) else ForwardFrame.Error(raw(rest.decodeToString().trim().take(MAX_ERROR)))
  }

  private companion object {
    const val MAX_ERROR = 500
  }
}
