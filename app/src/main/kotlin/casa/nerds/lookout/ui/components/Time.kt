package casa.nerds.lookout.ui.components

import java.time.Duration
import java.time.Instant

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
