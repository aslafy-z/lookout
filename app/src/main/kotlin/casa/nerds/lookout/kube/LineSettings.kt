package casa.nerds.lookout.kube

/**
 * What a line gives to names, `NAME=value`, anywhere on it: in a file of properties, a script, the
 * arguments of a command, a connection string, the query of an address.
 */
internal object LineSettings {
  /** What is given to [name], from [start] to [end] of its line, with its quotes if it has some. */
  class Setting(val name: String, val start: Int, val end: Int)

  /** What a line is of: any text, a script, where a blank ends what a name is given, or one word of a command, where it does not. */
  enum class Kind {
    TEXT,
    SCRIPT,
    WORD,
  }

  /** Those of [line], a line of [kind], that are a credential, by their name, and the words left in place of one. */
  fun credentials(line: String, kind: Kind = Kind.TEXT): List<Setting> {
    if ('=' !in line) return emptyList()
    val found = mutableListOf<Setting>()
    var match = SET.find(line)
    while (match != null) {
      val name = match.groupValues[1]
      val from = match.range.first
      val at = match.range.last + 1
      val word = WORD.matchAt(line, at)
      val end = if (word != null) at + word.value.length else if (ChartValues.isCredential(name)) endOf(line, from, at, kind) else null
      if (end != null) found += Setting(name, at, end)
      match = SET.find(line, end ?: at)
    }
    return found
  }

  /** The quote that is open at [at] of [line]; null when none is. */
  fun quoteAt(line: String, at: Int): Char? {
    var quote: Char? = null
    var i = 0
    while (i < at) {
      val c = line[i]
      if (c == '\\') i++ else if (c == quote) quote = null else if (quote == null && (c == '"' || c == '\'' && !isApostrophe(line, i))) quote = c
      i++
    }
    return quote
  }

  /** Where the [quote] that is open at [at] of [line] closes; the end of the line when it does not. */
  fun closeOf(line: String, at: Int, quote: Char): Int {
    var i = at
    while (i < line.length && line[i] != quote) i += if (line[i] == '\\') 2 else 1
    return minOf(i, line.length)
  }

  /** Whether what stands at [at] of [line] is put there by a shell, a command or a variable; the whole of it when it has to end at [end]. */
  fun isShell(line: String, at: Int, end: Int? = null): Boolean = SHELL.matchAt(line, at).let { it != null && (end == null || it.range.last + 1 == end) }

  private fun isApostrophe(line: String, i: Int): Boolean = i > 0 && line[i - 1].isLetterOrDigit()

  /**
   * Where what is given at [at] to the name at [from] ends, within the quotes that are open there;
   * null when it is nothing of its own, or what a shell puts there. It goes up to the next name, or
   * up to a blank for an argument ([isArgument]), but one that is a word by itself, and in a script.
   */
  private fun endOf(line: String, from: Int, at: Int, kind: Kind): Int? {
    val around = quoteAt(line, from)
    val most = if (around == null) line.length else line.indexOf(around, at).let { if (it < 0) line.length else it }
    if (most == at || isShell(line, at)) return null
    val closed = if (line[at] in "\"'") QuotedText.closing(line, at, line.length)?.takeIf { BOUND.matchesAt(line, it) } else null
    if (closed != null) return closed.takeIf { ChartValues.isOwn(line.substring(at + 1, it - 1)) && !isShell(line, at + 1, it - 1) }
    // What is between quotes within it goes with it, `ab"c d"`: neither a blank nor a name there ends it.
    val last = if (kind == Kind.SCRIPT) SCRIPT_ENDS else if (isArgument(line, from) && !(kind == Kind.WORD && from == 0)) BLANKS else ""
    val rest = QUOTES.replace(line.substring(at, most)) { "x".repeat(it.value.length) }.takeWhile { it !in last }
    val end = at + rest.substring(0, NEXT.find(rest)?.range?.first ?: rest.length).trimEnd().length
    return end.takeIf { ChartValues.isOwn(line.substring(at, it)) }
  }

  /** Whether the name at [at] is that of an argument, `--password=x`, `run -e PASSWORD=x`: not the first of its line, or of its quotes, nor one after a `;`, whose value may have blanks. */
  private fun isArgument(line: String, at: Int): Boolean {
    if (line[at] == '-') return true
    if (at > 0 && line[at - 1] in "\"'") return false
    val before = line.substring(0, at).replace(EXPORT, "").trimEnd().lastOrNull()
    return before != null && before !in ";,("
  }

  /** A name and what stands between it and its value. */
  private const val NAME = """([\w./-]+)[ \t]*=>?(?![=>~])[ \t]*(?=\S)"""
  private val SET = Regex("""(?<![\w./$-])$NAME""")
  private val NEXT = Regex("""(?:[ \t]*[;,&][ \t]*|[ \t]+)$NAME""")
  private val EXPORT = Regex("""\b(?:export|set|env|EXPORT|SET|ENV)[ \t]+$""")

  /** What ends a value without quotes: a blank, and between two commands a mark. */
  private const val BLANKS = " \t"
  private const val SCRIPT_ENDS = "$BLANKS;|"

  private val QUOTES = Regex(""""[^"\\]*+(?:\\.[^"\\]*+)*+"|'[^']*'""")

  /** What may follow a value. */
  private const val AFTER = """(?=$|[\s;,&|`)"'\\\]\}])"""
  private val BOUND = Regex(AFTER)

  /** The word that stands for a credential, with what may follow it. */
  const val WORD_AND_AFTER = """<hidden(?:, [\w. ]*)?>$AFTER"""
  private val WORD = Regex(WORD_AND_AFTER)

  /** What a shell replaces: a command, a variable. */
  private val SHELL = Regex("""(?:\$\([^)]*\)|\$[A-Z_][A-Z0-9_]*|`[^`]*`)$AFTER""")
}
