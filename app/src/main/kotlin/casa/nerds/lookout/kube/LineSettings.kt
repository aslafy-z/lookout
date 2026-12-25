package casa.nerds.lookout.kube

/**
 * What a line gives to names, `NAME=value`, anywhere on it: in a file of properties, a script, the
 * arguments of a command, a connection string, the query of an address.
 */
internal object LineSettings {
  /** What is given to [name], from [start] to [end] of its line, with its quotes if it has some. */
  class Setting(val name: String, val start: Int, val end: Int)

  /** Those of [line] that are a credential, by their name, and the words left in place of one. */
  fun credentials(line: String): List<Setting> {
    if ('=' !in line) return emptyList()
    val found = mutableListOf<Setting>()
    var read = 0
    var quote: Char? = null
    var match = SET.find(line)
    while (match != null) {
      val name = match.groupValues[1]
      val from = match.range.first
      val at = match.range.last + 1
      while (read < from) {
        val c = line[read]
        if (c == '\\') read++ else if (c == quote) quote = null else if (quote == null && (c == '"' || c == '\'' && !isApostrophe(line, read))) quote = c
        read++
      }
      val word = WORD.matchAt(line, at)
      val end = if (word != null) at + word.value.length else if (ChartValues.isCredential(name)) endOf(line, from, at, quote) else null
      if (end != null) found += Setting(name, at, end)
      match = SET.find(line, end ?: at)
    }
    return found
  }

  private fun isApostrophe(line: String, i: Int): Boolean = i > 0 && line[i - 1].isLetterOrDigit()

  /**
   * Where what is given at [at] to the name at [from] ends, both between two [around] when these
   * are not null; null when it is nothing of its own, or what a shell puts there. It goes up to the
   * next name, or for an argument ([isArgument]) up to a blank.
   */
  private fun endOf(line: String, from: Int, at: Int, around: Char?): Int? {
    val most = if (around == null) line.length else line.indexOf(around, at).let { if (it < 0) line.length else it }
    if (most == at || SHELL.matchesAt(line, at)) return null
    val closed = if (line[at] in "\"'") QuotedText.closing(line, at, line.length)?.takeIf { BOUND.matchesAt(line, it) } else null
    if (closed != null) return closed.takeIf { ChartValues.isOwn(line.substring(at + 1, it - 1)) }
    // What is between quotes within it goes with it, `ab"c d"`: neither a blank nor a name there ends it.
    val rest = QUOTES.replace(line.substring(at, most)) { "x".repeat(it.value.length) }.let { if (isArgument(line, from)) it.substringBefore(' ').substringBefore('\t') else it }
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

  private val QUOTES = Regex(""""(?:[^"\\]|\\.)*"|'[^']*'""")

  /** What may follow a value. */
  private const val AFTER = """(?=$|[\s;,&)"'\]\}])"""
  private val BOUND = Regex(AFTER)
  private val WORD = Regex("""<hidden(?:, [\w. ]*)?>$AFTER""")

  /** What a shell replaces: a command, a variable. */
  private val SHELL = Regex("""(?:\$\([^)]*\)|\$[A-Z_][A-Z0-9_]*|`[^`]*`)$AFTER""")
}
