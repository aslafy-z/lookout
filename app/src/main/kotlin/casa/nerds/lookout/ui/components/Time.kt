package casa.nerds.lookout.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import casa.nerds.lookout.R
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
