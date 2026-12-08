package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * The standard five-field cron syntax as Karpenter reads the schedule of a disruption budget
 * (robfig/cron's standard parser, in UTC): minute, hour, day of month, month, day of week, with
 * lists, ranges, steps, the names of months and days, and the `@daily` family of descriptors.
 * Day of month and day of week are or-ed when both are restricted, as cron does.
 */
object Cron {

  private val DESCRIPTORS =
    mapOf(
      "@yearly" to "0 0 1 1 *",
      "@annually" to "0 0 1 1 *",
      "@monthly" to "0 0 1 * *",
      "@weekly" to "0 0 * * 0",
      "@daily" to "0 0 * * *",
      "@midnight" to "0 0 * * *",
      "@hourly" to "0 * * * *",
    )

  private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec").withIndex().associate { it.value to it.index + 1 }
  private val DAYS = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat").withIndex().associate { it.value to it.index }

  /** One parsed schedule: the values each field allows, and whether the two day fields were left open. */
  class Schedule internal constructor(
    private val minutes: Set<Int>,
    private val hours: Set<Int>,
    private val days: Set<Int>,
    private val months: Set<Int>,
    private val weekdays: Set<Int>,
    private val anyDay: Boolean,
    private val anyWeekday: Boolean,
  ) {
    /** Whether the schedule fires at the minute of [t], in UTC. */
    fun fires(t: Instant): Boolean {
      val z = t.atZone(ZoneOffset.UTC)
      if (z.minute !in minutes || z.hour !in hours || z.monthValue !in months) return false
      val day = z.dayOfMonth in days
      val weekday = z.dayOfWeek.value % 7 in weekdays
      return if (anyDay || anyWeekday) day && weekday else day || weekday
    }
  }

  /** [expression] parsed, or null when it is not one cron understands. */
  fun parse(expression: String): Schedule? {
    val text = DESCRIPTORS[expression.trim().lowercase()] ?: expression.trim()
    val fields = text.split(Regex("\\s+"))
    if (fields.size != 5) return null
    val minutes = field(fields[0], 0, 59, emptyMap()) ?: return null
    val hours = field(fields[1], 0, 23, emptyMap()) ?: return null
    val days = field(fields[2], 1, 31, emptyMap()) ?: return null
    val months = field(fields[3], 1, 12, MONTHS) ?: return null
    // 7 is Sunday too.
    val weekdays = field(fields[4], 0, 7, DAYS)?.map { it % 7 }?.toSet() ?: return null
    return Schedule(minutes, hours, days, months, weekdays, open(fields[2]), open(fields[4]))
  }

  private fun open(field: String) = field == "*" || field == "?"

  private fun field(text: String, low: Int, high: Int, names: Map<String, Int>): Set<Int>? {
    val out = HashSet<Int>()
    for (part in text.lowercase().split(',')) {
      val (range, step) = part.split('/').let { if (it.size == 2) it[0] to (it[1].toIntOrNull() ?: return null) else if (it.size == 1) it[0] to 1 else return null }
      if (step <= 0) return null
      val (from, to) =
        when {
          range == "*" || range == "?" -> low to high
          '-' in range -> (value(range.substringBefore('-'), names) ?: return null) to (value(range.substringAfter('-'), names) ?: return null)
          // A start with a step runs to the end of the field.
          else -> (value(range, names) ?: return null).let { it to if (step > 1) high else it }
        }
      if (from < low || to > high || from > to) return null
      for (v in from..to step step) out += v
    }
    return out
  }

  private fun value(text: String, names: Map<String, Int>): Int? = text.toIntOrNull() ?: names[text]

  /**
   * Whether a window of [duration] opened by [schedule] holds [now]: the schedule fired after
   * [now] less [duration] and by [now], as Karpenter tells an active budget. Null when the schedule does
   * not parse.
   */
  fun within(schedule: String, duration: Duration, now: Instant): Boolean? {
    val parsed = parse(schedule) ?: return null
    var t = now.truncatedTo(ChronoUnit.MINUTES)
    val start = now.minus(duration)
    while (t.isAfter(start)) {
      if (parsed.fires(t)) return true
      t = t.minus(1, ChronoUnit.MINUTES)
    }
    return false
  }

  /** The next time [schedule] fires after [now], looked for up to [horizon] ahead; null past it or when it does not parse. */
  fun next(schedule: String, now: Instant, horizon: Duration = Duration.ofDays(8)): Instant? {
    val parsed = parse(schedule) ?: return null
    var t = now.truncatedTo(ChronoUnit.MINUTES).plus(1, ChronoUnit.MINUTES)
    val end = now.plus(horizon)
    while (!t.isAfter(end)) {
      if (parsed.fires(t)) return t
      t = t.plus(1, ChronoUnit.MINUTES)
    }
    return null
  }

  /** A Go duration ("720h", "1h30m", "90s") as a [Duration]; null for "Never" or what does not read. */
  fun goDuration(text: String?): Duration? {
    if (text.isNullOrBlank()) return null
    val parts = Regex("(\\d+(?:\\.\\d+)?)(h|ms|m|s)").findAll(text)
    var total = Duration.ZERO
    var read = ""
    for (p in parts) {
      val n = p.groupValues[1].toDouble()
      total +=
        when (p.groupValues[2]) {
          "h" -> Duration.ofSeconds((n * 3600).toLong())
          "m" -> Duration.ofSeconds((n * 60).toLong())
          "s" -> Duration.ofMillis((n * 1000).toLong())
          else -> Duration.ofMillis(n.toLong())
        }
      read += p.value
    }
    return if (read.isNotEmpty() && read == text) total else null
  }
}
