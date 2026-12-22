package casa.nerds.lookout.ui.logs

/**
 * What makes a line an error ([LogLine.isError]). [REGEX] says it; [mayMatch] runs first, one
 * cheap pass over the characters that lets through only the lines [REGEX] could match, so most
 * lines (a kernel's, a quiet service's) never run it. The answer is [REGEX]'s whatever the pass.
 */
internal object ErrorWords {
  private const val LEVELS = "ERRO?|FTL|FATA|PNC|PANI|DPANIC|CRIT(?:ICAL)?|EMERG(?:ENCY)?|SEVERE"

  /**
   * The error words: error, fatal, panic, exception and traceback anywhere, in any case; a name
   * of what was thrown, capitalized, that ends in `Error` or `Exception` before a colon and a space,
   * a closing bracket or the end (`RuntimeException: `, `[ONNXRuntimeError]`, `ValueError`), not a
   * field (`lastError: null`, `LastError:<nil>`); the
   * short level words of console loggers in capitals, as a level is written, among the first
   * three words (zerolog `ERR`, `FTL`, `PNC`; logrus `ERRO`, `FATA`, `PANI`; zap `DPANIC`; Python
   * and Monolog `CRITICAL`, Monolog `EMERGENCY` after its channel; supervisord `CRIT`;
   * java.util.logging `SEVERE`); the `E` and `F` of a klog header; and a level in square brackets
   * anywhere, nginx writing `[crit]`, `[alert]` and `[emerg]` in lower case, Apache after its
   * module (`[ssl:emerg]`). Further in a line, `CRITICAL` is a value (a scanner's severity), and
   * in lower case these short words are words of a sentence.
   */
  val REGEX =
    Regex(
      """\b(?i:error|fatal|panic|exception|traceback)\b""" +
        """|\b[A-Z]\w*(?:Error|Exception)(?::(?=\s|$)|]|$)""" +
        """|^(?:\S+\s+){0,2}(?:\w+\.)?(?:$LEVELS)\b""" +
        """|\[(?:\w+:)?(?:$LEVELS|(?i:crit|alert|emerg))]""" +
        """|^[EF]\d{4} \d\d:\d\d:\d\d\.\d+\s+\d+ """
    )

  /**
   * Whether [REGEX] may match [text]: a klog `E` or `F` header, or, in any case, a start that every
   * word of [REGEX] has (`err`, `fata`, `ftl`, `pani`, `pnc`, `crit`, `emerg`, `severe`,
   * `exception`, `traceback`, `alert`). Never false where [REGEX] matches.
   */
  fun mayMatch(text: String): Boolean {
    // Any decimal digit: `\d` of Android's regex (ICU) is not ASCII only.
    if (text.length > 1 && (text[0] == 'E' || text[0] == 'F') && Character.isDigit(text.codePointAt(1))) return true
    val last = text.length - 3
    var i = 0
    while (i <= last) {
      val found =
        when (text[i].code or 0x20) {
          'e'.code -> text.follows(i, "rr") || text.follows(i, "merg") || text.follows(i, "xception")
          'f'.code -> text.follows(i, "ata") || text.follows(i, "tl")
          'p'.code -> text.follows(i, "ani") || text.follows(i, "nc")
          'c'.code -> text.follows(i, "rit")
          's'.code -> text.follows(i, "evere")
          't'.code -> text.follows(i, "raceback")
          'a'.code -> text.follows(i, "lert")
          else -> false
        }
      if (found) return true
      i++
    }
    return false
  }

  fun matches(text: String): Boolean = mayMatch(text) && REGEX.containsMatchIn(text)

  /** Whether [rest] follows the character at [i], in any case. */
  private fun String.follows(i: Int, rest: String): Boolean = regionMatches(i + 1, rest, 0, rest.length, ignoreCase = true)
}
