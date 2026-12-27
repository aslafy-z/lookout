package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The credentials in what a container is given to run: its command and its arguments, those of its
 * probes and hooks, and the values of its variables, which often hold options too. The page of the
 * object, its YAML, the editor and the requests read them with this one rule.
 */
internal object CommandLines {
  private val WORDS = listOf("command", "args")
  private const val VARIABLES = "env"
  private const val VALUE = "value"

  /** Whether the string at [path] of an object is read so: an item of a command, or the value of a variable. */
  fun isOne(path: List<String>): Boolean =
    path.size > 1 && (path[path.size - 2] in WORDS && path.last().toIntOrNull() != null || path.last() == VALUE && path.getOrNull(path.size - 3) == VARIABLES)

  /** The paths, as [InlineCredentials.paths] gives them, of the words of [holder], at [path], that the flag before them asks for: `["--password", "x"]`. The arguments go on from the command. */
  fun asked(holder: JsonObject, path: List<String>): List<List<String>> {
    if (WORDS.none { it in holder }) return emptyList()
    val words = WORDS.flatMap { key -> (holder[key] as? JsonArray).orEmpty().mapIndexed { i, word -> (path + key + "$i") to (word as? JsonPrimitive)?.contentOrNull.orEmpty() } }
    return words.zipWithNext().mapNotNull { (flag, word) -> word.first.takeIf { isAsked(flag.second, word.second) } }
  }

  /** Whether [word] is the credential the [flag] before it asks for. */
  fun isAsked(flag: String, word: String): Boolean = NAME.matches(flag) && ChartValues.isCredential(flag) && !word.startsWith("-") && ChartValues.isOwn(word)

  /** What [text], a word of a command, is read as: a script goes on after a blank. */
  fun kind(text: String): LineSettings.Kind = if (SCRIPT.containsMatchIn(text)) LineSettings.Kind.SCRIPT else LineSettings.Kind.WORD

  /** The credentials of [text], a word of a command or the value of a variable: those [read] in it as in any text, and those its lines give ([given]). */
  fun spots(text: String, read: List<ChartSpot>): List<ChartSpot> {
    var from = 0
    val told = text.split(LINE_END).flatMap { line -> given(line).map { spot(text, it.names, from + it.start, from + it.end) }.also { from += line.length + 1 } }
    val all = mutableListOf<ChartSpot>()
    for (one in (read.filterNot { isPut(it.value) } + told).sortedWith(compareBy({ it.start }, { -it.end }))) {
      val last = all.lastOrNull()
      if (last == null || one.start >= last.end) all += one else all[all.lastIndex] = joined(text, last, one)
    }
    return all
  }

  /**
   * What [last] and [one], which starts within it, are together. The same value without the quotes
   * of a script around it, or a word in place of a credential, is told by [one] alone, but a word
   * with something of the value before it: that is still to hide.
   */
  private fun joined(text: String, last: ChartSpot, one: ChartSpot): ChartSpot {
    val names = last.names + one.names
    return when {
      one.isWord && (last.isWord || bare(text.substring(last.start, one.start)).isEmpty()) -> one.copy(names = names)
      one.end > last.end -> spot(text, names, last.start, one.end)
      one.start == last.start && one.end == last.end -> last.copy(names = names)
      bare(one.value) == bare(last.value) -> one.copy(names = names)
      else -> last
    }
  }

  /** [value] without the quotes a script writes around it: `"'$PASSWORD'"` leaves its own for what it puts there. */
  private fun bare(value: String): String = value.trim('"', '\'', '\\')

  /** Whether a shell puts [value] there, a command or a variable. */
  private fun isPut(value: String): Boolean = bare(value).let { LineSettings.isShell(it, 0, it.length) }

  /** [text], a command on a line, with [word] in place of the credentials it gives; a word that is there already stays. */
  fun hidden(text: String, word: String): String = buildString {
    var from = 0
    for (one in given(text).map { spot(text, it.names, it.start, it.end) }) {
      if (one.isWord) continue
      append(text, from, one.start).append(one.written(word))
      from = one.end
    }
    append(text, from, text.length)
  }

  /** Whether [text], a YAML being typed that may not parse yet, has a credential in a command or in the value of a variable. */
  fun isIn(text: String): Boolean {
    if (!LISTS.containsMatchIn(text)) return false
    fun shows(said: String) = !InlineCredentials.isWord(said.trim('"', '\''))
    val onLine =
      text.lineSequence().any { line ->
        val key = KEY.find(line)
        val name = key?.groupValues?.get(1)?.trim('"', '\'')
        val rest = if (key == null) line else line.substring(key.range.last + 1).trim()
        if (name == null || name in WORDS || name == VALUE) given(rest).any { shows(rest.substring(it.start, it.end)) }
        else ChartValues.isCredential(name) && ChartValues.isOwn(rest) && shows(rest)
      }
    return onLine || FLAG_AND_WORD.findAll(text).any { isAsked(it.groupValues[1], it.groupValues[2]) && shows(it.groupValues[2]) }
  }

  /** A credential of a line, from [start] to [end], under its [names]; what tells of it starts at [from]. */
  private class Given(val names: Set<String>, val from: Int, val start: Int, val end: Int)

  /**
   * The credentials of [line]: what is given to a name, `password=x` or `"token": "x"`, the word
   * after a flag, `--password x`, the text SQL gives to `PASSWORD`, and what an `Authorization`
   * header says. In order, none over another: two that meet, or one whose name is within another,
   * are one.
   */
  private fun given(line: String): List<Given> {
    val all =
      told(line, ASSIGNED) { match ->
        // The tag of an image, `acme/token-api:v1`, or the login of an address, which has its own rule.
        val isPart = match.groupValues[2] == ":" && line.getOrNull(match.range.first - 1) == '/'
        match.groupValues[1].takeIf { !isPart && ChartValues.isCredential(it) }
      } +
        told(line, FLAG) { match -> match.groupValues[1].trim('"', '\'').takeIf(ChartValues::isCredential) } +
        told(line, SQL) { PASSWORD } +
        told(line, SQL_DOUBLE) { PASSWORD } +
        listOf(OTHER_HEADER, HEADER, SCHEME).flatMap { header -> told(line, header) { AUTHORIZATION_HEADER } }
    val apart = mutableListOf<Given>()
    for (one in all.sortedWith(compareBy({ it.start }, { -it.end }))) {
      val last = apart.lastOrNull()
      if (last == null || one.from >= last.end) apart += one else apart[apart.lastIndex] = Given(last.names + one.names, last.from, last.start, maxOf(last.end, one.end))
    }
    return apart
  }

  /** What each match of [sign] in [line] gives, in its last group, to the name [named] tells. One that gives nothing may have another in its value. */
  private fun told(line: String, sign: Regex, named: (MatchResult) -> String?): List<Given> {
    val all = mutableListOf<Given>()
    var from = 0
    while (true) {
      val match = sign.find(line, from) ?: return all
      val one = named(match)?.let { given(line, it, match) }
      if (one != null) all += one
      from = one?.end ?: (match.range.last + 1 - match.groupValues.last().length)
    }
  }

  /** What [match] gives to [name]; null when it is nothing of its own, or what a shell puts there. */
  private fun given(line: String, name: String, match: MatchResult): Given? {
    val value = match.groupValues.last()
    val start = match.range.last + 1 - value.length
    // Between quotes that opened before it, the value ends with them.
    val around = LineSettings.quoteAt(line, start)
    var end = if (around == null) match.range.last + 1 else minOf(LineSettings.closeOf(line, start, around), match.range.last + 1)
    // What closes there and did not open there is of what is around it.
    while (end > start + 1 && line[end - 1].let { last -> last in "}])" && value.none { it in "{[(" } || last in "\"'" && value.count { it == last } == 1 }) end--
    if (end <= start) return null
    val said = spot(line, setOf(name), start, end)
    val own = bare(said.value)
    val elsewhere = isPut(own) || said.token.quote == null && (LineSettings.isShell(own, 0) || LineSettings.isShell(line, start))
    return if (elsewhere || !ChartValues.isOwn(own)) null else Given(said.names, match.range.first, start, end)
  }

  /** The credential of [text] from [start] to [end], with its quotes if it has some. */
  private fun spot(text: String, names: Set<String>, start: Int, end: Int): ChartSpot {
    val written = text.substring(start, end)
    val quote = written.first().takeIf { it in "\"'" && written.length > 1 && QuotedText.closing(written, 0, written.length) == written.length }
    return ChartSpot(names, start, end, ChartToken(written, block = false, quote), if (quote == null) written else written.substring(1, written.length - 1), flow = false, indent = "")
  }

  /** The word that stands for a credential, with what may follow it. */
  private const val WORD = LineSettings.WORD_AND_AFTER

  /** What stands between two escaped quotes. */
  private const val ESCAPED = """(?<=\\["'])[^\\]*+(?:\\[^"'][^\\]*+)*+(?=\\["'])"""

  private const val AUTHORIZATION_HEADER = "Authorization"
  private const val PASSWORD = "PASSWORD"

  /** Where a line of a script ends: not after a backslash, which has it go on. */
  private val LINE_END = Regex("""(?<!\\)\n""")

  /** A flag alone: `--password`. */
  private val NAME = Regex("""--?[A-Za-z][\w.-]*""")

  /** A name of a credential, its sign and its value inside a text: `password=x`, `"token": "x"`. The next parameter of an address is not of it, and between escaped quotes, `\"password\": \"x\"`, it ends with them. */
  private val ASSIGNED = Regex("""(?<![\w.-])([\w.-]*(?:${ContainerStart.SECRET_WORD}[\w.-]*|KEY))(\\?["']?\s*[=:]\s*(?:\\["'])?)($WORD|$ESCAPED|"[^"]*"?|'[^']*'?|(?:[^\s,;&]++|&(?![\w.-]+=))++)""", RegexOption.IGNORE_CASE)

  /** What stands between two words of a script: blanks, and the end of a line that goes on. */
  private const val BLANK = """(?=[ \t\\])[ \t]*+(?:\\\n[ \t]*+)*+"""

  /** A flag, between quotes or not, and the word after it. */
  private val FLAG = Regex("""(?<![\w./$-])(--?[A-Za-z][\w.-]*|"--?[A-Za-z][\w.-]*"|'--?[A-Za-z][\w.-]*')$BLANK(?!-|\\(?:\s|$))($WORD|"[^"]*"?|'[^']*'?|[^\s;|&`]+)""")

  /** The text SQL gives as a password, `PASSWORD 'x'`, `IDENTIFIED BY 'x'`, also as a script writes its quotes between single ones: `'\''x'\''`. */
  private val SQL = Regex("""(?<![\w$\{.-])(?:PASSWORD|IDENTIFIED(?:[ \t]++WITH[ \t]++\S++)?[ \t]++BY)(?:[ \t]++\(?|\()[ \t]*+(?:'\\''|'"'"')?($WORD|(?<='\\'')[^']+|(?<='"'"')[^']+|'[^']*+(?:''[^']*+)*+'?)""", RegexOption.IGNORE_CASE)

  /** The same between double quotes, escaped or not, where SQL takes a text between them: `IDENTIFIED BY "x"`, `PASSWORD("x")`. */
  private val SQL_DOUBLE =
    Regex("""(?<![\w$\{.-])(?:PASSWORD[ \t]*+\(|IDENTIFIED(?:[ \t]++WITH[ \t]++\S++)?[ \t]++BY[ \t]*+\(?)[ \t]*+(?:\\")?($WORD|$ESCAPED|"[^"]*+(?:""[^"]*+)*+"?)""", RegexOption.IGNORE_CASE)

  /** What an `Authorization` header says after its scheme, as a header is given to a flag or a variable, and what follows a scheme alone; a `$(VARIABLE)` names where it is. */
  private const val AUTHORIZATION = """(?i:authorization)["']?\s*[=:]\s*["']?"""
  private const val SCHEMES = """(?i:(?:basic|bearer|digest|token)(?:\s+|%20))"""
  private val HEADER = Regex("""$AUTHORIZATION$SCHEMES?+(?!\$)($WORD|[^\s,;"']+)""")

  /** One of a scheme not known here, `ApiKey abc`: both words, as the first may be the credential; neither a flag, an address nor a setting is the second. */
  private val OTHER_HEADER = Regex("""$AUTHORIZATION(?!\$|<hidden|$SCHEMES)([^\s,;"']+\s+(?![-$]|\w+://|\w+=[^=\s])[^\s,;"']+)""")
  private val SCHEME = Regex("""\b(?i:basic|bearer)(?:\s+|%20)(?!\$)($WORD|(?=[^\s,;"']*[A-Z0-9=])[^\s,;"']{6,})""")

  /** What only a script has: several commands, several lines, or a flag after a blank. */
  private val SCRIPT = Regex("""[;&|](?:\s|$)|\n|\s-""")

  /** The lists that hold such texts, a key at the start of a line of YAML, and a flag with the item after it. */
  private val LISTS = Regex("""\b(?:${(WORDS + VARIABLES).joinToString("|")})["']?\s*:""")
  private val KEY = Regex("""^\s*(?:-\s+)*("[^"]+"|'[^']+'|[\w./-]+)\s*:(?=\s|$)""")
  private val FLAG_AND_WORD = Regex("""(?<![\w./$-])(--?[A-Za-z][\w.-]*)["']?[ \t]*(?:,|\\\n|\n[ \t]*-[ \t])\s*["']?([^\s"',\]]+)""")
}
