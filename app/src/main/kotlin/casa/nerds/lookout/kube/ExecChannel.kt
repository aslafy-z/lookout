package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Words
import kotlinx.serialization.Serializable

/** How a command run in a container ended, as the API server tells it on the error channel. */
sealed interface ExecStatus {
  data object Success : ExecStatus

  data class Exit(val code: Int) : ExecStatus

  /** No exit code: the command never started, or the runtime gave up on it. */
  data class Failure(val message: String) : ExecStatus
}

/**
 * The framing of `v4.channel.k8s.io` and `v5.channel.k8s.io`: binary WebSocket messages whose
 * first byte names the channel. v5 adds the close message, which ends stdin and leaves the
 * other channels open.
 */
object ExecChannel {
  const val STDIN = 0
  const val STDOUT = 1
  const val STDERR = 2
  const val ERROR = 3
  const val RESIZE = 4
  const val CLOSE = 255

  const val V5 = "v5.channel.k8s.io"
  const val V4 = "v4.channel.k8s.io"

  /** Offered in this order: the API server takes the first it speaks. */
  val PROTOCOLS = listOf(V5, V4)

  fun frame(channel: Int, data: ByteArray): ByteArray = byteArrayOf(channel.toByte()) + data

  /** The channel and payload of [message], or null for a message with no channel byte. */
  fun unframe(message: ByteArray): Pair<Int, ByteArray>? =
    if (message.isEmpty()) null else (message[0].toInt() and 0xff) to message.copyOfRange(1, message.size)

  /** The v5 message that closes [channel] from the client's side. */
  fun close(channel: Int): ByteArray = byteArrayOf(CLOSE.toByte(), channel.toByte())

  /** The terminal size message of the resize channel. */
  fun resize(columns: Int, rows: Int): ByteArray = frame(RESIZE, """{"Width":$columns,"Height":$rows}""".toByteArray())

  /**
   * Reads the Status that ends a command: `Success`, or a failure whose `NonZeroExitCode`
   * reason carries the code in an `ExitCode` cause. Any other failure keeps its message.
   */
  fun parseStatus(json: String): ExecStatus {
    val status = runCatching { KubeClient.json.decodeFromString(ExecStatusBody.serializer(), json) }.getOrNull() ?: return ExecStatus.Failure(json.trim().take(300))
    if (status.status == "Success") return ExecStatus.Success
    val code = status.details?.causes.orEmpty().firstOrNull { it.reason == "ExitCode" }?.message?.toIntOrNull()
    if (status.reason == "NonZeroExitCode" && code != null) return ExecStatus.Exit(code)
    return ExecStatus.Failure(status.message ?: status.reason ?: Words.say(txt(R.string.exec_failed_no_message)))
  }
}

@Serializable private data class ExecStatusBody(val status: String? = null, val message: String? = null, val reason: String? = null, val details: ExecStatusDetails? = null)

@Serializable private data class ExecStatusDetails(val causes: List<ExecStatusCause> = emptyList())

@Serializable private data class ExecStatusCause(val reason: String? = null, val message: String? = null)
