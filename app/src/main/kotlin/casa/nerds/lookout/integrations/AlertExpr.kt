package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** What an alerting rule holds against what: it fires while [measured] is [op] (`>`, `<`, `==`…) the [bar]. */
data class AlertExpr(val measured: String, val op: String, val bar: String) {

  /** The [bar] when it is a number, written out or worked out ("60 * 15"); null when it is a query of its own. */
  val level: Double? = number(bar)

  companion object {
    /** The expression of the rule in the address an alert comes from, as Prometheus and the ruler of Mimir write it; vmalert gives none. */
    fun inAddress(url: String?): String? =
      url
        ?.substringAfter('?', "")
        ?.substringBefore('#')
        ?.split("&")
        ?.firstOrNull { it.startsWith("$ADDRESS=") }
        ?.let { runCatching { URLDecoder.decode(it.substringAfter('='), "UTF-8") }.getOrNull() }
        ?.ifBlank { null }

    /**
     * The comparison that makes [expr] fire, null when none does (`absent(…)`) or when any of
     * several can (`or`). What `and` and `unless` only hold back comes out as their first operand
     * measured it.
     */
    fun of(expr: String): AlertExpr? {
      val whole = bare(uncommented(expr))
      val parts = outside(whole)
      if (parts.any { it.word in EITHER }) return null
      parts.firstOrNull { it.word == "and" || it.word == "unless" }?.let { return of(whole.substring(0, it.at)) }
      val compared = parts.filter { it.word in MIRRORED }
      val last = compared.lastOrNull() ?: return null
      // Without `bool` each comparison passes on what it measured: the first one holds it.
      val first = if (parts.any { it.word == "bool" }) last else compared.first()
      val left = bare(whole.substring(0, first.at))
      val right = bare(whole.substring(last.at + last.word.length).replaceFirst(MATCHING, ""))
      if (left.isEmpty() || right.isEmpty()) return null
      return if (number(left) == null) AlertExpr(left, last.word, right) else if (number(right) == null) AlertExpr(right, MIRRORED.getValue(last.word), left) else null
    }

    /** [text] without its comments, each from a `#` in no string to the end of its line. */
    private fun uncommented(text: String): String = buildString {
      var i = 0
      while (i < text.length) {
        val c = text[i]
        val stop =
          when (c) {
            '#' -> text.indexOf('\n', i).takeIf { it >= 0 } ?: text.length
            in QUOTES -> end(text, i)
            else -> i + 1
          }
        if (c != '#') append(text, i, stop)
        i = stop
      }
    }

    /** [text] without the brackets around the whole of it. */
    private fun bare(text: String): String {
      val t = text.trim()
      return if (t.startsWith('(') && end(t, 0) == t.length) bare(t.substring(1, t.length - 1)) else t
    }

    /** The number [text] comes to, null when it asks for a series. */
    private fun number(text: String): Double? {
      val t = bare(text)
      NUMBER.matchEntire(t)?.let { return t.toDoubleOrNull() }
      // The last of the weakest operators splits first. A sign is no operator: nothing, or another operator, stands before it.
      val signs = outside(t).filter { p -> p.word in SIGNS && t.substring(0, p.at).trimEnd().lastOrNull().let { it != null && it !in "+-*/" } }
      val split = signs.lastOrNull { it.word == "+" || it.word == "-" } ?: signs.lastOrNull() ?: return null
      val a = number(t.substring(0, split.at)) ?: return null
      val b = number(t.substring(split.at + 1)) ?: return null
      return when (split.word) {
        "+" -> a + b
        "-" -> a - b
        "*" -> a * b
        else -> a / b
      }
    }

    private class Part(val at: Int, val word: String)

    /** The operators and the words of [text] that stand in no bracket and in no string, words in lower case. */
    private fun outside(text: String): List<Part> {
      val parts = mutableListOf<Part>()
      var i = 0
      while (i < text.length) {
        val c = text[i]
        when {
          c in OPEN || c in QUOTES -> i = end(text, i)
          c in "<>=!" -> {
            val op = if (text.getOrNull(i + 1) == '=') "$c=" else "$c"
            parts += Part(i, op)
            i += op.length
          }
          c.isDigit() || c == '.' -> i += NUMERAL.matchAt(text, i)?.value?.length ?: 1
          isName(c) -> {
            val stop = (i until text.length).firstOrNull { !isName(text[it]) } ?: text.length
            parts += Part(i, text.substring(i, stop).lowercase())
            i = stop
          }
          else -> {
            if (!c.isWhitespace()) parts += Part(i, "$c")
            i++
          }
        }
      }
      return parts
    }

    /** The index after what opens at [start] in [text], a bracket or a string: the end of [text] when nothing closes it. */
    private fun end(text: String, start: Int): Int {
      val quote = text[start].takeIf { it in QUOTES }
      var i = start + 1
      while (i < text.length) {
        val c = text[i]
        when {
          quote != null && c == '\\' && quote != '`' -> i += 2
          quote != null && c == quote -> return i + 1
          quote == null && c in ")]}" -> return i + 1
          quote == null && (c in OPEN || c in QUOTES) -> i = end(text, i)
          else -> i++
        }
      }
      return text.length
    }

    private fun isName(c: Char) = c.isLetterOrDigit() || c == '_' || c == ':'

    private const val ADDRESS = "g0.expr"
    private const val OPEN = "([{"
    private const val QUOTES = "\"'`"

    /** The words that let another expression answer in the place of the first: `or`, and those VictoriaMetrics adds. */
    private val EITHER = setOf("or", "default", "if", "ifnot")

    /** Each comparison with the one that says the same from its other side. */
    private val MIRRORED = mapOf(">" to "<", "<" to ">", ">=" to "<=", "<=" to ">=", "==" to "==", "!=" to "!=")
    private val SIGNS = setOf("+", "-", "*", "/")

    /** What may stand between a comparison and its right side. */
    private val MATCHING = Regex("""^\s*(bool\b\s*)?((on|ignoring)\s*\([^)]*\)\s*)?(group_(left|right)\b\s*(\([^)]*\)\s*)?)?""", RegexOption.IGNORE_CASE)
    private val NUMBER = Regex("""[-+]?(\d+\.?\d*|\.\d+)([eE][-+]?\d+)?""")

    /** A number inside an expression, with the unit a duration has. */
    private val NUMERAL = Regex("""[\d.]+([eE][-+]?\d+)?\w*""")
  }
}

/** The rules behind the alerts, as what evaluates them tells: vmalert, a Prometheus, the ruler of Mimir. */
object AlertRules {

  /** The groups of alerting rules [engine] evaluates, those of the rules called [name] alone where it can tell them apart. */
  suspend fun groups(kube: KubeClient, engine: Integration, name: String? = null): List<RuleGroup> {
    val only = name?.let { "&rule_name%5B%5D=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
    return kube.get(engine.service!!.proxyPath(engine.pathPrefix + "/api/v1/rules?type=alert$only"), RulesReply.serializer(), engine.headers).data.groups
  }

  /** The expression of the rule among [groups] that [alert] comes from, by its name and its labels; null when two that differ fit. */
  fun expression(groups: List<RuleGroup>, alert: AmAlert): String? = of(groups, alert).map { it.query }.filter { it.isNotBlank() }.distinct().singleOrNull()

  /**
   * What the rule among [groups] that [alert] comes from has its alerts say, with the labels of
   * [alert] in their places and "…" where a value measured then would stand. Without the texts
   * that choose their words (`if`, `range`), and none when two rules that differ fit.
   */
  fun annotations(groups: List<RuleGroup>, alert: AmAlert): Map<String, String> =
    of(groups, alert).map { it.annotations }.distinct().singleOrNull().orEmpty().mapNotNull { (name, text) -> filled(text, alert.labels)?.let { name to it } }.toMap()

  private fun of(groups: List<RuleGroup>, alert: AmAlert): List<RuleState> =
    // A label written as a template has another value on each alert.
    groups.flatMap { it.rules }.filter { rule -> rule.name == alert.name && rule.labels.all { (k, v) -> "{{" in v || alert.labels[k] == v } }

  private fun filled(text: String, labels: Map<String, String>): String? {
    if (TEMPLATE.findAll(text).any { it.groupValues[1].substringBefore(' ') in CHOOSING }) return null
    return TEMPLATE.replace(text) { m -> LABEL.matchEntire(m.groupValues[1])?.let { labels[it.groupValues[1]].orEmpty() } ?: "…" }
  }

  /** One place of a template, and in it a label of the alert as a rule names it. */
  private val TEMPLATE = Regex("""\{\{-?\s*(.*?)\s*-?\}\}""")
  private val LABEL = Regex("""(?:\${'$'}labels|\.Labels)\.(\w+)""")
  private val CHOOSING = setOf("if", "else", "end", "range", "with", "define", "template", "block")
}

/** What a rule measured for one alert over time, and what it is held against when that moves too. */
data class AlertLines(val measured: List<Point>, val bar: List<Point> = emptyList()) {

  companion object {
    private val HOUR: Duration = Duration.ofHours(1)

    /** What shows ahead of an alert: an hour before what its rule holds against it, which most rules wait an hour on at most. */
    private val AHEAD: Duration = Duration.ofHours(2)
    private val DAYS: Duration = Duration.ofDays(2)

    /** How far back a series is looked for before it is read. */
    private val LOOK: Duration = Duration.ofMinutes(5)
    private const val NAME = "__name__"
    private val LABEL = Regex("[a-zA-Z_][a-zA-Z0-9_]*")

    /**
     * The window that shows an alert [started] some time before [now] from its start and before:
     * two hours ahead of it, or a quarter of the time since when that is more, in whole hours, or
     * in whole days from two on. One that [ended] shows from two hours ahead of it to an hour after.
     */
    fun window(started: Instant, now: Instant, ended: Instant? = null): MetricWindow {
      if (ended != null) return MetricWindow.between(started.minus(AHEAD), minOf(ended.plus(HOUR), now), now)
      val since = Duration.between(started, now).coerceAtLeast(Duration.ZERO)
      val span = since + maxOf(AHEAD, since.dividedBy(4))
      return MetricWindow(if (span <= DAYS) Duration.ofHours(up(span, HOUR)) else Duration.ofDays(up(span, Duration.ofDays(1))))
    }

    /** How many of [unit] it takes to hold [span]. */
    private fun up(span: Duration, unit: Duration): Long = (span.seconds + unit.seconds - 1) / unit.seconds

    /**
     * The series among [all] an alert of [labels] is about: none of its labels says another
     * thing than the alert, and it shares the most with it. The metrics that count the alert can
     * have more labels than it, as an Alertmanager may drop some.
     */
    fun own(all: List<Series>, labels: Map<String, String>): Series? =
      all
        .filter { s -> s.labels.all { (k, v) -> k == NAME || (labels[k] ?: v) == v } }
        .maxByOrNull { s -> s.labels.count { (k, v) -> labels[k] == v } }

    /** [query] for the one series of [labels]: a rule over every pod of a cluster would answer a line for each. */
    fun only(query: String, labels: Map<String, String>): String {
      val own = labels.filterKeys { it != NAME && LABEL.matches(it) }
      if (own.isEmpty()) return query
      val one = own.entries.fold("vector(1)") { q, (k, v) -> "label_replace($q, \"$k\", ${quoted(v)}, \"\", \"\")" }
      return "($query) and on (${own.keys.joinToString(", ")}) $one"
    }

    /** [value] as `label_replace` puts it in place, where a dollar names a group. */
    private fun quoted(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "$$") + "\""

    /** What [expr] measured for the alert of [labels] that [started] then, over [window]. */
    suspend fun read(prom: Prom, expr: AlertExpr, labels: Map<String, String>, started: Instant, window: MetricWindow, timeoutMs: Long): AlertLines = coroutineScope {
      suspend fun line(query: String): List<Point> {
        // The labels first, on one point each: as of now, or of the start for a series that has ended since.
        val now = prom.range(query, LOOK, points = 1, timeoutMs = timeoutMs)
        val all = if (own(now, labels) != null) now else prom.range(query, LOOK, points = 1, timeoutMs = timeoutMs, endAt = started)
        val mine = own(all, labels) ?: return emptyList()
        val asked = if (all.size == 1) query else only(query, mine.labels)
        return own(prom.range(asked, window.duration, timeoutMs = timeoutMs, endAt = window.end), labels)?.points.orEmpty().filter { it.value.isFinite() }
      }
      val bar = async { if (expr.level == null) line(expr.bar) else emptyList() }
      AlertLines(line(expr.measured), bar.await())
    }
  }
}
