package casa.nerds.lookout.page

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * How a ConfigMap or Secret value is packed when it is no text to read: its compression
 * ([format]) and whether the compressed bytes are written as base64 ([base64]), as Helm keeps a
 * release. The row says so in place of drawing it; a copy still takes the value whole.
 */
data class Packing(val format: String, val base64: Boolean) {
  /** Whether Android reads it by itself, so the row offers its text ([gunzip]). */
  val reads: Boolean
    get() = format == GZIP

  companion object {
    private const val GZIP = "gzip"

    /** The most bytes of a value unpacked: a few kilobytes can hold gigabytes of zeros. */
    const val MOST_BYTES = 1024 * 1024

    /**
     * The text packed in [base64], gzip written as base64: its first [most] bytes, and whether
     * that is all of it. Null when it is broken or holds no text. Off the main thread only.
     */
    fun gunzip(base64: String, most: Int = MOST_BYTES): Unpacked? =
      runCatching {
          val out = ByteArrayOutputStream()
          var whole = true
          GZIPInputStream(Base64.getMimeDecoder().decode(base64).inputStream()).use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
              val n = input.read(buffer, 0, minOf(buffer.size, most + 1 - out.size()))
              if (n < 0) break
              out.write(buffer, 0, n)
              if (out.size() > most) {
                whole = false
                break
              }
            }
          }
          // The cut may fall inside a character: its first bytes are dropped with it.
          val text = out.toByteArray().let { if (whole) it.decodeToString() else it.decodeToString(0, most).trimEnd(REPLACEMENT) }
          Unpacked(text, whole).takeIf { text.none { c -> c == REPLACEMENT || (c.isISOControl() && c !in "\n\r\t") } }
        }
        .getOrNull()

    private const val REPLACEMENT = '\uFFFD'

    private val MAGIC =
      listOf(
        // With its method, deflate, the only one gzip writes: a random value rarely starts so.
        GZIP to byteArrayOf(0x1f, 0x8b.toByte(), 0x08),
        "zstd" to byteArrayOf(0x28, 0xb5.toByte(), 0x2f, 0xfd.toByte()),
        "bzip2" to byteArrayOf(0x42, 0x5a, 0x68),
        "xz" to byteArrayOf(0xfd.toByte(), 0x37, 0x7a, 0x58, 0x5a, 0x00),
        "zip" to byteArrayOf(0x50, 0x4b, 0x03, 0x04),
      )

    /** The compression [bytes] start with, or null. */
    fun of(bytes: ByteArray): String? = MAGIC.firstOrNull { (_, magic) -> bytes.size >= magic.size && magic.indices.all { bytes[it] == magic[it] } }?.first

    /** How [bytes] are packed: compressed, or text that is base64 of compressed bytes; null for anything else. */
    fun of(bytes: ByteArray, text: String?): Packing? = of(bytes)?.let { Packing(it, base64 = false) } ?: text?.let(::ofBase64)?.let { Packing(it, base64 = true) }

    /** The compression of the bytes [text] gives as base64, read from its first characters only. */
    fun ofBase64(text: String): String? {
      val head = text.trimStart().take(HEAD).let { it.take(it.length / 4 * 4) }
      if (head.length < 4) return null
      return runCatching { Base64.getDecoder().decode(head) }.getOrNull()?.let(::of)
    }

    /** Enough base64 characters for the longest magic number. */
    private const val HEAD = 12
  }
}

/** What a compressed value holds: its [text], and whether that is the [whole] of it. */
data class Unpacked(val text: String, val whole: Boolean)
