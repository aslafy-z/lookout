package casa.nerds.lookout.intake

/**
 * Base45 (RFC 9285): bytes as the 45 characters of a QR code's alphanumeric mode, two bytes in
 * three characters, so a code carries almost as many bytes as in its byte mode and stays text.
 */
object Base45 {
  private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"

  fun encode(bytes: ByteArray): String =
    buildString(bytes.size / 2 * 3 + 2) {
      var i = 0
      while (i + 1 < bytes.size) {
        val n = (bytes[i].toInt() and 0xFF) * 256 + (bytes[i + 1].toInt() and 0xFF)
        append(ALPHABET[n % 45]).append(ALPHABET[n / 45 % 45]).append(ALPHABET[n / 2025])
        i += 2
      }
      if (i < bytes.size) {
        val n = bytes[i].toInt() and 0xFF
        append(ALPHABET[n % 45]).append(ALPHABET[n / 45])
      }
    }

  /** The bytes [text] encodes, or null when it is not Base45. */
  fun decode(text: String): ByteArray? {
    if (text.length % 3 == 1) return null
    val out = ByteArray(text.length / 3 * 2 + if (text.length % 3 == 2) 1 else 0)
    var at = 0
    var i = 0
    while (i < text.length) {
      val c = ALPHABET.indexOf(text[i])
      val d = ALPHABET.indexOf(text[i + 1])
      if (c < 0 || d < 0) return null
      if (i + 2 < text.length) {
        val e = ALPHABET.indexOf(text[i + 2])
        val n = c + d * 45 + e * 2025
        if (e < 0 || n > 0xFFFF) return null
        out[at++] = (n shr 8).toByte()
        out[at++] = n.toByte()
        i += 3
      } else {
        val n = c + d * 45
        if (n > 0xFF) return null
        out[at++] = n.toByte()
        i += 2
      }
    }
    return out
  }
}
