package casa.nerds.lookout.intake

import casa.nerds.lookout.R
import casa.nerds.lookout.store.PastedConfig
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What came in from another app or a QR code and waits for its owner: the [text] of what may be
 * a config, or the [refusal] that says why there is none. [cluster] is the key of the cluster
 * whose page asked for it: a talosconfig is paired with it, or with the cluster in use when that
 * is null, and a kubeconfig that does not hold it says so. It lives in memory only and never
 * prints its text.
 */
class Incoming private constructor(val text: String?, val refusal: Txt?, val cluster: String?) {
  companion object {
    /** No kubeconfig or talosconfig comes near this size; what is larger is not read. */
    const val MAX_BYTES = 1 shl 20

    /** The config [text] holds, plain, as base64 or in a Secret. */
    fun ofText(text: String, cluster: String? = null) = Incoming(PastedConfig.held(text), null, cluster)

    fun refused(why: Txt) = Incoming(null, why, null)

    /** The [bytes] read from what another app handed over or a picked file, null when they could not be read. */
    fun ofBytes(bytes: ByteArray?, cluster: String? = null): Incoming =
      when {
        bytes == null -> refused(txt(R.string.import_unreadable))
        bytes.size > MAX_BYTES -> refused(txt(R.string.import_too_large))
        else -> ofText(decoded(bytes), cluster)
      }

    /** The text of a file: UTF-8, or UTF-16 when its first two bytes say so, as `>` writes it in Windows PowerShell. */
    private fun decoded(bytes: ByteArray): String {
      fun marked(first: Int, second: Int) = bytes.size >= 2 && bytes[0] == first.toByte() && bytes[1] == second.toByte()
      val charset = if (marked(0xFF, 0xFE)) Charsets.UTF_16LE else if (marked(0xFE, 0xFF)) Charsets.UTF_16BE else Charsets.UTF_8
      return bytes.toString(charset).removePrefix("\uFEFF")
    }

    /** What the stream [open] gives holds, read up to [MAX_BYTES] and no further. */
    fun ofStream(cluster: String? = null, open: () -> InputStream?): Incoming =
      try {
        val stream = open() ?: return refused(txt(R.string.import_unreadable))
        stream.use { it.upTo(MAX_BYTES)?.let { bytes -> ofBytes(bytes, cluster) } ?: refused(txt(R.string.import_too_large)) }
      } catch (_: Exception) {
        refused(txt(R.string.import_unreadable))
      }
  }
}

/** What an intent of another app hands over: shared text, or a file to read from the provider that offers it. */
sealed interface HandedOver {
  class Text(val text: String) : HandedOver {
    override fun equals(other: Any?) = other is Text && other.text == text

    override fun hashCode() = text.hashCode()

    override fun toString() = "Text"
  }

  /** The `content:` address of the file. */
  data class File(val uri: String) : HandedOver

  data object Nothing : HandedOver

  companion object {
    private const val SEND = "android.intent.action.SEND"
    private const val VIEW = "android.intent.action.VIEW"

    /**
     * What an intent with this [action] hands over: a share carries its [text] or its [stream]
     * (the file wins, some apps add its name as text), "open with" its [data]. Only a provider
     * is read: a path would be opened with the rights of Lookout itself.
     */
    fun of(action: String?, text: CharSequence?, stream: String?, data: String?): HandedOver =
      when (action) {
        SEND -> stream?.let(::file) ?: text?.toString()?.takeIf { it.isNotBlank() }?.let(::Text) ?: Nothing
        VIEW -> data?.let(::file) ?: Nothing
        else -> Nothing
      }

    private fun file(uri: String): File? = if (uri.startsWith("content://", ignoreCase = true)) File(uri) else null
  }
}

/** Everything the stream holds, or null when that is more than [limit] bytes: no more than that is ever kept. */
fun InputStream.upTo(limit: Int): ByteArray? {
  val out = ByteArrayOutputStream()
  val buffer = ByteArray(8192)
  while (true) {
    val n = read(buffer)
    if (n < 0) return out.toByteArray()
    if (out.size() + n > limit) return null
    out.write(buffer, 0, n)
  }
}

/** Where a scan was asked from: a talosconfig it reads is paired with [cluster], or with the cluster in use when that is null. */
class ScanRequest(val cluster: String?) {
  /** What the codes read so far hold: it outlives the screen, so a lock or a turn of the phone loses no code. */
  val scan = QrScan()
}

/** The configs on their way in: one shared or scanned that waits to be confirmed, and the scan that runs. */
class ConfigIntake {
  val pending = MutableStateFlow<Incoming?>(null)
  val scan = MutableStateFlow<ScanRequest?>(null)
}
