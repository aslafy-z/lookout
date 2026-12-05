package casa.nerds.lookout.ui.components

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A short age such as "now", "4 min", "3 h" or "2 d". */
fun ago(then: Instant?, now: Instant): String {
  if (then == null) return ""
  val d = Duration.between(then, now).coerceAtLeast(Duration.ZERO)
  return when {
    d.toMinutes() < 1 -> "now"
    d.toHours() < 1 -> "${d.toMinutes()} min"
    d.toDays() < 1 -> "${d.toHours()} h"
    else -> "${d.toDays()} d"
  }
}

/** The same age as a phrase: "just now" or "4 min ago". */
fun agoPhrase(then: Instant?, now: Instant): String = ago(then, now).let { if (it == "now") "just now" else if (it.isEmpty()) "" else "$it ago" }

private val CLOCK = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** [at] as a date and a time of day, in [zone]: the phone's unless told. */
fun clock(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String = CLOCK.format(at.atZone(zone))
