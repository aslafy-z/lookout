package casa.nerds.lookout.intake

import casa.nerds.lookout.R
import casa.nerds.lookout.store.PastedConfig
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** What a scan knows after one more code. None of these prints what was read. */
sealed interface QrRead {
  /** The whole file was read. */
  class Config(val text: String) : QrRead

  /** The code holds part of a file: the parts in [have] were read, of [count]. */
  data class Partial(val have: List<Int>, val count: Int) : QrRead

  data class Refused(val why: Txt) : QrRead
}

/**
 * Reads a kubeconfig or a talosconfig from QR codes, one code at a time. Two kinds of code are
 * taken:
 * - the file as it is, as the text of one code;
 * - the file packed and spread over one or more codes, each holding
 *   `LOOKOUTQR1:<id>:<part>/<parts>:<data>`. The data of all parts, joined in order, is the
 *   Base45 (RFC 9285) of the gzip of the file; the id is the first 8 hexadecimal digits, in
 *   capitals, of the SHA-256 of the file. Every character is of the alphanumeric mode of QR
 *   codes, which holds 4296 of them where the byte mode holds 2953 bytes.
 *
 * The codes of one file come in any order. One scan holds what it read in memory only.
 */
class QrScan {
  private var id: String? = null
  private var count = 0
  private val parts = sortedMapOf<Int, String>()

  fun read(code: String): QrRead {
    if (FAMILY.matches(code)) return part(code)
    val text = PastedConfig.held(code)
    return if (PastedConfig.of(text) == PastedConfig.UNKNOWN) QrRead.Refused(txt(R.string.scan_not_config)) else QrRead.Config(text)
  }

  private fun part(code: String): QrRead {
    val header = HEADER.matchEntire(code) ?: return QrRead.Refused(txt(R.string.scan_unreadable))
    val (fileId, index, total, data) = header.destructured
    val of = total.toIntOrNull()?.takeIf { it in 1..MAX_PARTS } ?: return QrRead.Refused(txt(R.string.scan_unreadable))
    val at = index.toIntOrNull()?.takeIf { it in 1..of } ?: return QrRead.Refused(txt(R.string.scan_unreadable))
    if (id != null && (fileId != id || of != count)) return QrRead.Refused(txt(R.string.scan_other_file))
    id = fileId
    count = of
    parts[at] = data
    if (parts.size < of) return QrRead.Partial(parts.keys.toList(), of)
    val text = unpack(parts.values.joinToString(""), fileId)?.let { PastedConfig.held(it) }
    reset()
    return when {
      text == null -> QrRead.Refused(txt(R.string.scan_damaged))
      PastedConfig.of(text) == PastedConfig.UNKNOWN -> QrRead.Refused(txt(R.string.scan_not_config))
      else -> QrRead.Config(text)
    }
  }

  private fun reset() {
    id = null
    count = 0
    parts.clear()
  }

  /** The file the joined [data] of every part holds, or null when it is not the file [fileId] names. */
  private fun unpack(data: String, fileId: String): String? {
    val packed = Base45.decode(data) ?: return null
    val bytes = runCatching { GZIPInputStream(ByteArrayInputStream(packed)).use { it.upTo(MAX_BYTES) } }.getOrNull() ?: return null
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes).take(4).joinToString("") { "%02X".format(it) }
    return if (digest == fileId) bytes.decodeToString() else null
  }

  override fun toString() = "QrScan(${parts.size} of $count)"

  companion object {
    /** What one code holds at most, at the lowest error correction: bytes of any text, or characters of the alphanumeric mode. */
    const val CODE_BYTES = 2953
    const val CODE_CHARS = 4296

    /**
     * How much data a code of a packed file carries unless asked otherwise: with its header it
     * fits a code of 125 modules a side (version 27), which a phone reads off a screen far more
     * easily than the 177 of the largest.
     */
    const val PART_CHARS = 2000

    /** What a packed file may unpack to. */
    const val MAX_BYTES = Incoming.MAX_BYTES

    private const val MAX_PARTS = 64
    private val FAMILY = Regex("""LOOKOUTQR\d+:.*""", RegexOption.DOT_MATCHES_ALL)
    private val HEADER = Regex("""LOOKOUTQR1:([0-9A-F]{8}):(\d{1,3})/(\d{1,3}):([0-9A-Z $%*+\-./:]+)""")
  }
}
