package casa.nerds.lookout.text

import casa.nerds.lookout.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * When [then] was, as a clock time that names its day once it is not today, so it stays
 * unambiguous at any age: "14:02", "yesterday 14:02", "Tue 14:02" within the week, "3 Dec
 * 14:02" within the year, "3 Dec 2025" before it. A time ahead of [now] (a clock that drifts)
 * is told by its date like any other day.
 */
fun clockOf(then: Instant, now: Instant, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): Txt {
  val at = then.atZone(zone)
  val day = at.toLocalDate()
  val today = now.atZone(zone).toLocalDate()
  fun f(pattern: String) = DateTimeFormatter.ofPattern(pattern, locale).format(at)
  return when {
    day == today -> raw(f("HH:mm"))
    day == today.minusDays(1) -> txt(R.string.clock_yesterday, f("HH:mm"))
    day.isBefore(today) && day.isAfter(today.minusDays(WEEK)) -> raw(f("EEE HH:mm"))
    day.year == today.year -> raw(f("d MMM HH:mm"))
    else -> raw(f("d MMM yyyy"))
  }
}

private const val WEEK = 7L

/**
 * A day in the words of [clockOf], without its clock: "today", "yesterday", "Tue" within the
 * week, "3 Dec" within the year, "3 Dec 2025" before it. A day ahead of [today] is told by its date.
 */
fun dayOf(day: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): Txt {
  fun f(pattern: String) = DateTimeFormatter.ofPattern(pattern, locale).format(day)
  return when {
    day == today -> txt(R.string.day_today)
    day == today.minusDays(1) -> txt(R.string.day_yesterday)
    day.isBefore(today) && day.isAfter(today.minusDays(WEEK)) -> raw(f("EEE"))
    day.year == today.year -> raw(f("d MMM"))
    else -> raw(f("d MMM yyyy"))
  }
}
