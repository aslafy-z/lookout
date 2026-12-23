package casa.nerds.lookout.ui.logs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A structured log line read apart: its level, its message and the other fields in order. */
data class Structured(val level: String?, val message: String?, val fields: List<Pair<String, String>>) {
  val severe: Boolean
    get() = level?.let(::toneOf) == LevelTone.ERROR

  /** One line to read: `ERROR message  key=value key=value`. */
  fun render(): String =
    listOfNotNull(level?.uppercase(), message, fields.joinToString(" ") { (k, v) -> "$k=$v" }.ifEmpty { null }).joinToString("  ")
}

/** Reads JSON and logfmt log lines, the two structured formats most services write, and the level of zap's console lines. */
object StructuredLog {
  private val json = Json { isLenient = true }
  private val LEVEL = listOf("level", "lvl", "severity", "levelname", "log.level", "loglevel")
  private val MESSAGE = listOf("msg", "message", "MESSAGE", "log", "event")
  // The time column already shows when the line was written.
  private val TIME = listOf("ts", "time", "timestamp", "@timestamp", "t", "date")

  /** A value that tells a time of day: a clock, or the seconds or more since 1970. A date alone is something the line says. */
  private val CLOCK = Regex("""\d:\d\d|^\d{9,}(\.\d+)?$|^\d\.\d+[eE]\+?\d+$""")

  /**
   * A line of zap's console encoder, the time it starts with already in the time column: its
   * level, then the logger, the caller and the message, a tab between each. Its own time stays
   * at its start after the API's.
   */
  private val CONSOLE = Regex("""^(?:\d{4}-\d\d-\d\dT[^\t ]+\t)?(?i:(debug|info|warn|error|dpanic|panic|fatal))\t(.*)$""", RegexOption.DOT_MATCHES_ALL)
  private val PAIR = Regex("""([A-Za-z_@][\w.\-/@]*)=("[^"\\]*(?:\\.[^"\\]*)*"|\S*)""")

  /** The longest line read as logfmt: the engine keeps a step for each escape of a value, and gives up past some 100,000. */
  private const val LONGEST = 32_000

  fun parse(text: String): Structured? {
    val t = text.trim()
    return if (t.startsWith("{") && t.endsWith("}")) fromJson(t) else fromLogfmt(t)
  }

  /** A line whose collector already read it apart: [message], and its level among [fields]. */
  fun ofFields(message: String, fields: List<Pair<String, String>>): Structured = read(fields, message)

  /**
   * [pairs] with one taken as the level, one as the message unless [said] is it, and one as the
   * time, which the time column tells: the first of their names that holds something. The others
   * stay as fields, whatever their names.
   */
  private fun read(pairs: List<Pair<String, String?>>, said: String? = null): Structured {
    fun first(names: List<String>, takes: (String) -> Boolean = { it.isNotEmpty() }) = names.firstNotNullOfOrNull { name -> pairs.firstOrNull { it.first == name && it.second?.let(takes) == true } }
    val level = first(LEVEL)
    val message = if (said == null) first(MESSAGE) else null
    val taken = listOfNotNull(level, message, first(TIME, CLOCK::containsMatchIn))
    // A level or a message that holds nothing says nothing.
    val fields = pairs.filter { p -> taken.none { it === p } && !(p.second.isNullOrEmpty() && (p.first in LEVEL || p.first in MESSAGE)) }
    return Structured(level?.second?.let(::word), said ?: message?.second, fields.map { (k, v) -> k to (v ?: "null") })
  }

  /** Null for a line with nothing but its level and its time: it is shown as written. */
  private fun Structured.orNull(): Structured? = takeIf { !message.isNullOrEmpty() || fields.isNotEmpty() }

  /**
   * [line] read apart when it is structured: message as text, level and fields beside it. The
   * styles of the line as written do not fit its message: the message takes those of the codes
   * a JSON string held (escaped as `\u001b`), and the level and the fields lose theirs.
   */
  fun apply(line: LogLine): LogLine {
    // A console line's message is the end of the line as written: it keeps its styles.
    CONSOLE.matchEntire(line.text)?.let { m ->
      val message = AnsiText(line.text, line.styles).drop(m.groups[2]!!.range.first)
      val level = m.groupValues[1]
      return line.copy(text = message.text, styles = message.runs, level = level, severe = line.severe || Structured(level, null, emptyList()).severe)
    }
    val s = parse(line.text) ?: return line
    val message = Ansi.parse(s.message.orEmpty())
    val level = s.level?.let(Ansi::strip)
    return line.copy(text = message.text, styles = message.runs, level = level, fields = s.fields.map { (k, v) -> k to Ansi.strip(v) }, severe = line.severe || s.copy(level = level).severe)
  }

  /** The levels pino and bunyan write as numbers, in words. */
  private val NUMBERED = mapOf("10" to "trace", "20" to "debug", "30" to "info", "40" to "warn", "50" to "error", "60" to "fatal")

  private fun word(level: String): String = NUMBERED[level] ?: level

  private fun fromJson(t: String): Structured? {
    val obj = runCatching { json.parseToJsonElement(t) as? JsonObject }.getOrNull() ?: return null
    return read(obj.map { (k, v) -> k to if (v is JsonPrimitive) v.contentOrNull else v.toString() }).orNull()
  }

  /**
   * The pairs [t] is made of, one character at most between two, or null when it holds anything
   * else. Each is looked for where the one before ends, never further: a search along a long word
   * would try it again from each of its characters.
   */
  private fun pairs(t: String): List<MatchResult>? {
    val pairs = mutableListOf<MatchResult>()
    var at = 0
    while (at < t.length) {
      val pair = PAIR.matchAt(t, at) ?: (if (pairs.isEmpty() || at + 1 >= t.length) null else PAIR.matchAt(t, at + 1)) ?: return null
      pairs += pair
      at = pair.range.last + 1
    }
    return pairs
  }

  /** logfmt only when the whole line is pairs and names a level or a message. */
  private fun fromLogfmt(t: String): Structured? {
    if (t.length > LONGEST) return null
    val pairs = pairs(t)
    if (pairs == null || pairs.size < 2) return null
    val map = pairs.associate { it.groupValues[1] to it.groupValues[2].removeSurrounding("\"").replace("\\\"", "\"") }
    if (LEVEL.none(map::containsKey) && MESSAGE.none(map::containsKey)) return null
    return read(map.toList()).orNull()
  }
}
