package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * When a cron schedule fires, read as robfig/cron reads it for Kubernetes, Velero, Karpenter and
 * Argo CD. [parse] takes what a CronJob holds in `spec.schedule`: five fields (minute, hour, day
 * of the month, month, day of the week) with lists, ranges, steps and the names of months and
 * days, or a macro (`@hourly`, `@daily`, `@midnight`, `@weekly`, `@monthly`, `@yearly`,
 * `@annually`), in [zone]. `@every` is not read: it counts from the start of the controller,
 * which the cluster does not tell.
 */
class CronSchedule
private constructor(
  private val minutes: Set<Int>,
  private val hours: Set<Int>,
  private val days: Set<Int>,
  private val months: Set<Int>,
  private val weekdays: Set<Int>,
  /** One of the two day fields leaves every day to the other ([cronStar]). */
  private val anyDay: Boolean,
  val zone: ZoneId,
) {

  /**
   * The first run after [after] and no later than [within] from it, or null when there is none.
   * A day is stepped to by its date and an hour by its instant, so a time of day that a change of
   * clocks skips does not run that day, and one it repeats is found at its first passage.
   */
  fun next(after: Instant, within: Duration): Instant? {
    var t = after.atZone(zone).truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
    val end = after.plus(within)
    while (!t.toInstant().isAfter(end)) {
      when {
        t.monthValue !in months -> t = t.toLocalDate().withDayOfMonth(1).plusMonths(1).atStartOfDay(zone)
        !dayMatches(t) -> t = t.toLocalDate().plusDays(1).atStartOfDay(zone)
        t.hour !in hours -> t = t.plusMinutes(60L - t.minute)
        t.minute !in minutes -> t = t.plusMinutes(1)
        else -> return t.toInstant()
      }
    }
    return null
  }

  /** A day matches on either of its two fields when both narrow it, as cron has it. */
  private fun dayMatches(t: ZonedDateTime): Boolean {
    val day = t.dayOfMonth in days
    // java.time counts Monday as 1 and Sunday as 7; cron counts Sunday as 0.
    val weekday = t.dayOfWeek.value % 7 in weekdays
    return if (anyDay) day && weekday else day || weekday
  }

  /**
   * Whether a window of [length] that each run opens holds [now]: a run started after [now]
   * less [length] and no later than [now]. Karpenter reads the schedule and duration of a
   * disruption budget so.
   */
  fun opened(now: Instant, length: Duration): Boolean = next(now.minus(length), length) != null

  companion object {
    private val MACROS =
      mapOf("@yearly" to "0 0 1 1 *", "@annually" to "0 0 1 1 *", "@monthly" to "0 0 1 * *", "@weekly" to "0 0 * * 0", "@daily" to "0 0 * * *", "@midnight" to "0 0 * * *", "@hourly" to "0 * * * *")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val WEEKDAYS = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
    private val WEEKDAY_NAMES =
      listOf(R.string.cron_sunday, R.string.cron_monday, R.string.cron_tuesday, R.string.cron_wednesday, R.string.cron_thursday, R.string.cron_friday, R.string.cron_saturday)
    private val ZONE_PREFIX = Regex("^(?:CRON_TZ|TZ)=(\\S+)\\s+(.*)$")

    /**
     * [schedule] read in the zone [timeZone] names (`spec.timeZone`), else the one its `TZ=` or
     * `CRON_TZ=` prefix names, else UTC, the zone of a controller that is not told another.
     * Null when the schedule or the zone does not read.
     */
    fun parse(schedule: String, timeZone: String? = null): CronSchedule? {
      val prefixed = ZONE_PREFIX.find(schedule.trim())
      val zone = runCatching { (timeZone?.takeIf { it.isNotBlank() } ?: prefixed?.groupValues?.get(1))?.let(ZoneId::of) ?: ZoneOffset.UTC }.getOrNull() ?: return null
      val text = (prefixed?.groupValues?.get(2) ?: schedule).trim()
      return read(MACROS[text.lowercase()] ?: text, zone, lastWeekday = 7)
    }

    /**
     * [text] in [zone] when it is five fields and nothing else, as Argo CD reads a sync window: no
     * macro, no zone in front, and Sunday is 0 only. Null when Argo CD would refuse it too.
     */
    fun ofFields(text: String, zone: ZoneId): CronSchedule? = read(text.trim(), zone, lastWeekday = 6)

    /**
     * [schedule], read as [parse] does, in words for its common shapes ("Every day at 02:00 UTC", "Every 10 min"); null
     * for the others, which are shown as written, and for one that does not read.
     */
    fun words(schedule: String, timeZone: String? = null): Txt? {
      val zone = parse(schedule, timeZone)?.zone ?: return null
      val text = (ZONE_PREFIX.find(schedule.trim())?.groupValues?.get(2) ?: schedule).trim()
      val (minute, hour, day, month, weekday) = (MACROS[text.lowercase()] ?: text).split(Regex("\\s+"))
      val m = minute.toIntOrNull()
      val h = hour.toIntOrNull()
      val at = if (m != null && h != null) "%02d:%02d".format(h, m) else null
      val where = if (zone == ZoneOffset.UTC) "UTC" else zone.id
      val weekdayOnly = weekday.toIntOrNull()?.let { it % 7 } ?: WEEKDAYS.indexOf(weekday.lowercase()).takeIf { it >= 0 }
      val anyDay = day == "*" && weekday == "*"
      // A step that does not divide its unit starts over with it: "*/45" is not every 45 minutes.
      fun every(field: String, unit: Int): Int? = field.takeIf { it.startsWith("*/") }?.removePrefix("*/")?.toIntOrNull()?.takeIf { unit % it == 0 }
      val minutes = every(minute, 60)
      val hours = every(hour, 24)
      return when {
        month != "*" -> null
        hour == "*" && anyDay && minute == "*" -> txt(R.string.cron_every, "1 min")
        hour == "*" && anyDay && minutes != null -> txt(R.string.cron_every, "$minutes min")
        hour == "*" && anyDay && m != null -> txt(R.string.cron_hourly, "%02d".format(m))
        hours != null && anyDay && m != null -> txt(R.string.cron_every_hours, "$hours", "%02d".format(m))
        at == null -> null
        anyDay -> txt(R.string.cron_daily, at, where)
        day == "*" && weekdayOnly != null -> txt(R.string.cron_weekly, txt(WEEKDAY_NAMES[weekdayOnly]), at, where)
        day == "*" && weekday.lowercase() in setOf("1-5", "mon-fri") -> txt(R.string.cron_weekdays, at, where)
        weekday == "*" && day.toIntOrNull() != null -> txt(R.string.cron_monthly, day.toInt(), at, where)
        else -> null
      }
    }

    private fun read(text: String, zone: ZoneId, lastWeekday: Int): CronSchedule? {
      val fields = text.split(Regex("\\s+"))
      if (fields.size != 5) return null
      val minutes = field(fields[0], 0, 59) ?: return null
      val hours = field(fields[1], 0, 23) ?: return null
      val days = field(fields[2], 1, 31) ?: return null
      val months = field(fields[3], 1, 12, MONTHS, 1) ?: return null
      // Sunday is 0, and 7 as well where [lastWeekday] is 7.
      val weekdays = field(fields[4], 0, lastWeekday, WEEKDAYS, 0, last = 6)?.mapTo(mutableSetOf()) { it % 7 } ?: return null
      return CronSchedule(minutes, hours, days, months, weekdays, anyDay = cronStar(fields[2]) || cronStar(fields[4]), zone)
    }

    /** The values a field names between [min] and [max]; null when a part of it does not read. A value with a step runs up to [last]. */
    private fun field(text: String, min: Int, max: Int, names: List<String> = emptyList(), firstName: Int = 0, last: Int = max): Set<Int>? {
      fun value(word: String): Int? = word.toIntOrNull() ?: names.indexOf(word.lowercase()).takeIf { it >= 0 }?.plus(firstName)
      val values = mutableSetOf<Int>()
      for (part in text.split(',')) {
        val range = part.substringBefore('/')
        val step = if ('/' in part) part.substringAfter('/').toIntOrNull()?.takeIf { it > 0 } ?: return null else 1
        val (from, to) =
          when {
            range == "*" || range == "?" -> min to max
            '-' in range -> (value(range.substringBefore('-')) ?: return null) to (value(range.substringAfter('-')) ?: return null)
            // A single value with a step runs from it to the end of its unit.
            else -> (value(range) ?: return null).let { it to if ('/' in part) maxOf(it, last) else it }
          }
        if (from < min || to > max || from > to) return null
        values += from..to step step
      }
      return values
    }
  }
}

/**
 * Whether a day field leaves every day to the other one, as robfig/cron decides it for Kubernetes,
 * Velero, Karpenter and Argo CD: one of its parts is `*` or `?`, without a step or with a step of
 * 1. A larger step narrows it: every other day is no every day.
 */
private fun cronStar(field: String): Boolean = field.split(',').any { it.substringBefore('/') in setOf("*", "?") && ('/' !in it || it.substringAfter('/').toIntOrNull() == 1) }

/** The CronJobs that run soon, for "Coming up" on a quiet Now. */
object CronRuns {

  /**
   * The next run of each CronJob of a list answer (its `items`) within [within] of [now], the
   * soonest first. A suspended CronJob and one whose schedule does not read have none.
   */
  fun ahead(items: List<JsonObject>, now: Instant, within: Duration = QuietNow.RUN_AHEAD): List<ComingUp.Run> =
    items
      .mapNotNull { o ->
        val meta = o["metadata"] as? JsonObject
        val spec = o["spec"] as? JsonObject ?: return@mapNotNull null
        fun text(from: JsonObject?, key: String) = (from?.get(key) as? JsonPrimitive)?.contentOrNull
        if (text(spec, "suspend") == "true") return@mapNotNull null
        val at = CronSchedule.parse(text(spec, "schedule") ?: return@mapNotNull null, text(spec, "timeZone"))?.next(now, within) ?: return@mapNotNull null
        ComingUp.Run("CronJob", text(meta, "namespace").orEmpty(), text(meta, "name").orEmpty(), at)
      }
      .sortedWith(compareBy({ it.at }, { it.namespace }, { it.name }))
}
