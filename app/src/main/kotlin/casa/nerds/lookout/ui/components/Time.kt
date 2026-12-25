package casa.nerds.lookout.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ObjectFacts
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.runtime.produceState
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.delay

/** A short age such as "now", "4 min", "3 h" or "2 d". */
@Composable
@ReadOnlyComposable
fun ago(then: Instant?, now: Instant): String = if (then == null) "" else span(then, now) ?: stringResource(R.string.time_now)

/** The time from [then] to [now] as words around it need it: "40 s" where [ago] says "now", as in "for 40 s". */
fun lasted(then: Instant?, now: Instant): String = if (then == null) "" else ObjectFacts.age(Duration.between(then, now))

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

/** Today on the device's clock, read again each minute while the caller is composed: it changes at midnight only. */
@Composable
fun rememberToday(zone: ZoneId = ZoneId.systemDefault()): LocalDate = produceState(LocalDate.now(zone), zone) {
  while (true) {
    delay(60_000)
    value = LocalDate.now(zone)
  }
}.value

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
