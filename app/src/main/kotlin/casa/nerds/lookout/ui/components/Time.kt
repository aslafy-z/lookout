package casa.nerds.lookout.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import casa.nerds.lookout.R
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.runtime.produceState
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.util.Locale
import kotlinx.coroutines.delay

/** A short age such as "now", "4 min", "3 h" or "2 d". */
@Composable
@ReadOnlyComposable
fun ago(then: Instant?, now: Instant): String = if (then == null) "" else span(then, now) ?: stringResource(R.string.time_now)

/** The age in its largest unit, written the same in every language; null under a minute. */
private fun span(then: Instant, now: Instant): String? {
  val d = Duration.between(then, now).coerceAtLeast(Duration.ZERO)
  return when {
    d.toMinutes() < 1 -> null
    d.toHours() < 1 -> "${d.toMinutes()} min"
    d.toDays() < 1 -> "${d.toHours()} h"
    else -> "${d.toDays()} d"
  }
}

/** The same age as a phrase: "just now" or "4 min ago". */
@Composable
@ReadOnlyComposable
fun agoPhrase(then: Instant?, now: Instant): String =
  if (then == null) "" else span(then, now)?.let { stringResource(R.string.time_ago, it) } ?: stringResource(R.string.time_just_now)

/** The time now, read again every [every] ms while the caller is composed: what an age on screen is counted against. */
@Composable
fun rememberNow(every: Long = 30_000): Instant = produceState(Instant.now(), every) {
  while (true) {
    delay(every)
    value = Instant.now()
  }
}.value

/** The same age as a phrase, in text a notice holds: "just now" or "4 min ago". */
fun ageOf(then: Instant, now: Instant): Txt = span(then, now)?.let { txt(R.string.time_ago, it) } ?: txt(R.string.time_just_now)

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

/** Today on the device's clock, read again each minute while the caller is composed: it changes at midnight only. */
@Composable
fun rememberToday(zone: ZoneId = ZoneId.systemDefault()): LocalDate = produceState(LocalDate.now(zone), zone) {
  while (true) {
    delay(60_000)
    value = LocalDate.now(zone)
  }
}.value

private val CLOCK = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** [at] as a date and a time of day, in [zone]: the phone's unless told. */
fun clock(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String = CLOCK.format(at.atZone(zone))

/** [at] as a time of day, "14:32", with the weekday when it is not today, "Tue 14:32". */
fun timeOfDay(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
  val local = at.atZone(zone)
  return DateTimeFormatter.ofPattern(if (local.toLocalDate() == java.time.LocalDate.now(zone)) "HH:mm" else "EEE HH:mm").format(local)
}

/** What is left of [seconds], in its largest unit: "45 s", "12 min", "5 h" or "3 d". */
fun timeLeft(seconds: Long): String {
  val s = seconds.coerceAtLeast(0)
  return when {
    s < 60 -> "$s s"
    s < 3600 -> "${s / 60} min"
    s < 86_400 -> "${s / 3600} h"
    else -> "${s / 86_400} d"
  }
}
