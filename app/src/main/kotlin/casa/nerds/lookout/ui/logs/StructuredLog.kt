package casa.nerds.lookout.ui.logs

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A structured log line read apart: its level, its message and the other fields in order. */
data class Structured(val level: String?, val message: String?, val fields: List<Pair<String, String>>) {
  val severe: Boolean
    get() = level?.lowercase() in SEVERE

  /** One line to read: `ERROR message  key=value key=value`. */
  fun render(): String =
    listOfNotNull(level?.uppercase(), message, fields.joinToString(" ") { (k, v) -> "$k=$v" }.ifEmpty { null }).joinToString("  ")

  companion object {
    // Long and short forms: zerolog writes err, ftl and pnc, logrus erro, fata and pani, java.util.logging severe.
    private val SEVERE = setOf("error", "err", "erro", "fatal", "ftl", "fata", "panic", "pnc", "pani", "dpanic", "crit", "critical", "alert", "emerg", "emergency", "severe")
  }
}

/** Reads JSON and logfmt log lines, the two structured formats most services write, and the level of zap's console lines. */
object StructuredLog {
  private val json = Json { isLenient = true }
  private val LEVEL = listOf("level", "lvl", "severity", "levelname", "log.level", "loglevel")
  private val MESSAGE = listOf("msg", "message", "MESSAGE", "log", "event")
  // The time column already shows when the line was written.
  private val TIME = setOf("ts", "time", "timestamp", "@timestamp", "t", "date")
  private val SKIP = LEVEL.toSet() + MESSAGE + TIME
  /**
   * A line of zap's console encoder, the time it starts with already in the time column: its
   * level, then the logger, the caller and the message, a tab between each. Its own time stays
   * at its start after the API's.
   */
  private val CONSOLE = Regex("""^(?:\d{4}-\d\d-\d\dT[^\t ]+\t)?(?i:(debug|info|warn|error|dpanic|panic|fatal))\t(.*)$""", RegexOption.DOT_MATCHES_ALL)
  private val PAIR = Regex("""([A-Za-z_@][\w.\-/@]*)=("(?:[^"\\]|\\.)*"|\S*)""")

  fun parse(text: String): Structured? {
    CONSOLE.matchEntire(text)?.let { m -> return Structured(m.groupValues[1], m.groupValues[2], emptyList()) }
    val t = text.trim()
    return if (t.startsWith("{") && t.endsWith("}")) fromJson(t) else fromLogfmt(t)
  }

  /** A line whose collector already read it apart: [message], and its level among [fields]. */
  fun ofFields(message: String, fields: List<Pair<String, String>>): Structured =
    Structured(LEVEL.firstNotNullOfOrNull { key -> fields.firstOrNull { it.first == key }?.second }, message, fields.filter { it.first !in SKIP })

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

  private fun fromJson(t: String): Structured? {
    val obj = runCatching { json.parseToJsonElement(t) as? JsonObject }.getOrNull() ?: return null
    fun text(v: kotlinx.serialization.json.JsonElement) = (v as? JsonPrimitive)?.contentOrNull ?: v.toString()
    val level = LEVEL.firstNotNullOfOrNull { obj[it] }?.let(::text)
    val message = MESSAGE.firstNotNullOfOrNull { obj[it] }?.let(::text)
    return Structured(level, message, obj.filterKeys { it !in SKIP }.map { (k, v) -> k to text(v) })
  }

  /** logfmt only when the whole line is pairs and names a level or a message. */
  private fun fromLogfmt(t: String): Structured? {
    val pairs = PAIR.findAll(t).toList()
    if (pairs.size < 2 || pairs.sumOf { it.value.length } + pairs.size - 1 < t.length) return null
    val map = pairs.associate { it.groupValues[1] to it.groupValues[2].removeSurrounding("\"").replace("\\\"", "\"") }
    val level = LEVEL.firstNotNullOfOrNull { map[it] }
    val message = MESSAGE.firstNotNullOfOrNull { map[it] }
    if (level == null && message == null) return null
    return Structured(level, message, pairs.map { it.groupValues[1] to map.getValue(it.groupValues[1]) }.filter { it.first !in SKIP }.distinctBy { it.first })
  }
}
