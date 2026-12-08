package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * The `spec.schedule` of a Velero Schedule, which Velero reads with robfig/cron's standard
 * parser: what [CronSchedule] reads (five fields, macros, a `CRON_TZ=` or `TZ=` prefix, UTC
 * without one), and `@every <duration>`, which Velero counts from the schedule's last backup.
 */
class VeleroCron private constructor(private val cron: CronSchedule?, val every: Duration?, private val text: String) {

  /** The first run after [after], within [LOOK_AHEAD]; null when none comes that soon. */
  fun next(after: Instant): Instant? = every?.let { after.truncatedTo(ChronoUnit.SECONDS).plus(it) } ?: cron?.next(after, LOOK_AHEAD)

  /** The longest time between two runs, over the [RUNS] runs after [from]: how long the schedule may go without a backup. */
  fun period(from: Instant): Duration? {
    every?.let { return it }
    var last = next(from) ?: return null
    var longest = Duration.ZERO
    repeat(RUNS) {
      val run = next(last) ?: return longest.takeIf { d -> d > Duration.ZERO }
      Duration.between(last, run).let { if (it > longest) longest = it }
      last = run
    }
    return longest
  }

  /**
   * The schedule in words for its common shapes ("Every day at 02:00 UTC", "Every 6 h"), or
   * null for the others, which are shown as written.
   */
  fun words(): Txt? {
    every?.let { return txt(R.string.cron_every, ObjectFacts.age(it)) }
    val zone = cron?.zone ?: return null
    val body = text.trim().let { t -> if (t.startsWith("CRON_TZ=") || t.startsWith("TZ=")) t.substringAfter(' ').trim() else t }
    val fields = (MACROS[body.lowercase()] ?: body).split(Regex("\\s+"))
    if (fields.size != 5) return null
    val (minute, hour, day, month, weekday) = fields
    val m = minute.toIntOrNull()
    val h = hour.toIntOrNull()
    val at = if (m != null && h != null) "%02d:%02d".format(h, m) else null
    val where = if (zone == ZoneOffset.UTC) "UTC" else zone.id
    val weekdayOnly = weekday.toIntOrNull()?.let { it % 7 } ?: DAYS.indexOf(weekday.lowercase()).takeIf { it >= 0 }
    return when {
      month != "*" -> null
      hour == "*" && day == "*" && weekday == "*" && minute.startsWith("*/") -> txt(R.string.cron_every, "${minute.removePrefix("*/")} min")
      hour == "*" && day == "*" && weekday == "*" && m != null -> txt(R.string.cron_hourly, "%02d".format(m))
      hour.startsWith("*/") && day == "*" && weekday == "*" && m != null -> txt(R.string.cron_every_hours, hour.removePrefix("*/"), "%02d".format(m))
      at == null -> null
      day == "*" && weekday == "*" -> txt(R.string.cron_daily, at, where)
      day == "*" && weekdayOnly != null -> txt(R.string.cron_weekly, txt(WEEKDAYS[weekdayOnly]), at, where)
      weekday == "*" && day.toIntOrNull() != null -> txt(R.string.cron_monthly, day.toInt(), at, where)
      else -> null
    }
  }

  companion object {
    /** How far [next] looks: past a month, a run is not worth telling. */
    private val LOOK_AHEAD: Duration = Duration.ofDays(32)

    /** The runs [period] looks over: enough to meet a weekend in a schedule of weekdays. */
    private const val RUNS = 8

    private val MACROS = mapOf("@yearly" to "0 0 1 1 *", "@annually" to "0 0 1 1 *", "@monthly" to "0 0 1 * *", "@weekly" to "0 0 * * 0", "@daily" to "0 0 * * *", "@midnight" to "0 0 * * *", "@hourly" to "0 * * * *")
    private val DAYS = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
    private val WEEKDAYS = listOf(R.string.cron_sunday, R.string.cron_monday, R.string.cron_tuesday, R.string.cron_wednesday, R.string.cron_thursday, R.string.cron_friday, R.string.cron_saturday)

    /** [text] read as Velero reads it; null when Velero would refuse it. */
    fun parse(text: String): VeleroCron? {
      val t = text.trim()
      if (t.startsWith("@every ")) {
        val every = goDuration(t.removePrefix("@every ").trim())?.takeIf { !it.isNegative && !it.isZero } ?: return null
        // Under a second is rounded up to one, as robfig/cron does.
        return VeleroCron(null, maxOf(every.truncatedTo(ChronoUnit.SECONDS), Duration.ofSeconds(1)), t)
      }
      return CronSchedule.parse(t)?.let { VeleroCron(it, null, t) }
    }

    /** A Go duration ("1h30m", "90m", "1h0m0s", "45s"); null when it does not read as one. */
    fun goDuration(text: String): Duration? {
      val parts = Regex("(\\d+(?:\\.\\d+)?)(ns|us|µs|ms|s|m|h)").findAll(text).toList()
      if (parts.isEmpty() || parts.joinToString("") { it.value } != text) return null
      val nanos =
        parts.sumOf { p ->
          p.groupValues[1].toDouble() *
            when (p.groupValues[2]) {
              "h" -> 3.6e12
              "m" -> 6e10
              "s" -> 1e9
              "ms" -> 1e6
              "us", "µs" -> 1e3
              else -> 1.0
            }
        }
      return Duration.ofNanos(nanos.toLong())
    }
  }
}
