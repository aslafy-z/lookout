package casa.nerds.lookout.page

import java.util.Base64

/**
 * How a ConfigMap or Secret value is packed when it is no text to read: its compression
 * ([format]) and whether the compressed bytes are written as base64 ([base64]), as Helm keeps a
 * release. The row says so in place of drawing it; a copy still takes the value whole.
 */
data class Packing(val format: String, val base64: Boolean) {
  companion object {
    private val MAGIC =
      listOf(
        // With its method, deflate, the only one gzip writes: a random value rarely starts so.
        "gzip" to byteArrayOf(0x1f, 0x8b.toByte(), 0x08),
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
