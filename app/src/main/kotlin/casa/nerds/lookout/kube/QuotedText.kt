package casa.nerds.lookout.kube

/**
 * The text that [raw] writes between two [quote]s of YAML or JSON, with where each of its
 * characters is written: an escape takes several, and the end of a line that is folded all of its blanks.
 */
internal class QuotedText(private val raw: String, private val quote: Char) {
  private val starts = mutableListOf<Int>()
  private val ends = mutableListOf<Int>()

  val text: String = buildString {
    // Where lines are written with an escape or a blank line, the others are folded. Else each was meant as one.
    val folds = BLANK_LINE.containsMatchIn(raw) || quote == '"' && "\\n" in raw
    var i = 0
    while (i < raw.length) {
      val c = raw[i]
      i =
        when {
          quote == '\'' && raw.startsWith("''", i) -> put(c, i, i + 2)
          quote == '"' && c == '\\' && i + 1 < raw.length -> escaped(i)
          c == '\n' && folds -> folded(i)
          else -> put(c, i, i + 1)
        }
    }
  }

  /** Where the character [i] of [text] starts in [raw]. */
  fun start(i: Int): Int = starts[i]

  /** Where it ends there. */
  fun end(i: Int): Int = ends[i]

  /** Adds [c], written from [from] to [to], and gives where that ends. */
  private fun StringBuilder.put(c: Char, from: Int, to: Int): Int {
    append(c)
    starts += from
    ends += to
    return to
  }

  /** Reads the escape at [i] and gives where it ends; one that is not known is its backslash alone. */
  private fun StringBuilder.escaped(i: Int): Int {
    val c = raw[i + 1]
    if (c == '\n') return (i + 2 until raw.length).firstOrNull { raw[it] !in " \t" } ?: raw.length
    val hex = DIGITS[c]?.let { raw.substring(i + 2, minOf(i + 2 + it, raw.length)).takeIf { said -> said.length == it && said.all { d -> d in HEX } } }
    val said = if (hex == null) ESCAPES[c] else hex.toLong(16).let { if (it > Char.MAX_VALUE.code) '\uFFFD' else it.toInt().toChar() }
    return if (said == null) put('\\', i, i + 1) else put(said, i, i + 2 + (hex?.length ?: 0))
  }

  /** Reads the end of line at [i] with the blanks around it, and gives where the next line starts: a space, or a line less than there are. */
  private fun StringBuilder.folded(i: Int): Int {
    while (isNotEmpty() && raw[starts.last()] in " \t\r") {
      setLength(length - 1)
      val _ = starts.removeAt(starts.lastIndex)
      val _ = ends.removeAt(ends.lastIndex)
    }
    val to = (i until raw.length).firstOrNull { raw[it] !in " \t\r\n" } ?: raw.length
    val lines = raw.substring(i, to).count { it == '\n' }
    repeat(maxOf(1, lines - 1)) { val _ = put(if (lines == 1) ' ' else '\n', i, to) }
    return to
  }

  companion object {
    /** [mark], a quote, as it is written in texts between the quotes of [within], the inner one first. */
    fun coded(mark: Char, within: String): String =
      within.fold("$mark") { said, outer -> if (outer == '\'') said.replace("'", "''") else said.replace("\\", "\\\\").replace("\"", "\\\"") }

    /** Where the quote opened at [at] of [text] closes, after it; null when it does not before [limit]. */
    fun closing(text: String, at: Int, limit: Int): Int? {
      val quote = text[at]
      var i = at + 1
      while (i < limit) {
        if (quote == '"' && text[i] == '\\') i++ else if (text[i] == quote) if (quote == '\'' && i + 1 < limit && text[i + 1] == quote) i++ else return i + 1
        i++
      }
      return null
    }

    private val BLANK_LINE = Regex("""\n[ \t\r]*\n""")
    private const val HEX = "0123456789abcdefABCDEF"

    /** How many digits follow the escape of a character by its number. */
    private val DIGITS = mapOf('x' to 2, 'u' to 4, 'U' to 8)

    /** What an escape stands for (YAML 1.2, 5.7), those of JSON included. */
    private val ESCAPES =
      mapOf(
        '0' to '\u0000',
        'a' to '\u0007',
        'b' to '\b',
        't' to '\t',
        '\t' to '\t',
        'n' to '\n',
        'v' to '\u000B',
        'f' to '\u000C',
        'r' to '\r',
        'e' to '\u001B',
        ' ' to ' ',
        '"' to '"',
        '/' to '/',
        '\\' to '\\',
        'N' to '\u0085',
        '_' to '\u00A0',
        'L' to '\u2028',
        'P' to '\u2029',
      )
  }
}
