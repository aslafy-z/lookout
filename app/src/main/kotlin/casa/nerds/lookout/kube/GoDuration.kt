package casa.nerds.lookout.kube

import java.time.Duration

private val PART = Regex("(\\d+(?:\\.\\d*)?|\\.\\d+)(ns|us|µs|ms|s|m|h)")

private val NANOS = mapOf("ns" to 1L, "us" to 1_000L, "µs" to 1_000L, "ms" to 1_000_000L, "s" to 1_000_000_000L, "m" to 60_000_000_000L, "h" to 3_600_000_000_000L)

/** A duration as Go writes it (`1h`, `90m`, `1h30m0s`, `1.5h`), as the objects of the cluster hold them; null when it is not one. */
fun goDuration(text: String?): Duration? {
  val t = text?.trim().orEmpty()
  if (t.isEmpty()) return null
  if (t == "0") return Duration.ZERO
  val body = t.removePrefix("-").removePrefix("+")
  var nanos = 0.0
  var at = 0
  while (at < body.length) {
    val m = PART.matchAt(body, at) ?: return null
    nanos += m.groupValues[1].toDouble() * NANOS.getValue(m.groupValues[2])
    at = m.range.last + 1
  }
  if (at == 0) return null
  return Duration.ofNanos((if (t.startsWith("-")) -nanos else nanos).toLong())
}

/**
 * [duration], a Go duration of an object, for a row: whole days as days (`2160h` is "90 d"), as
 * Go has no unit above the hour, else as it is written without the zeros Go adds (`1h0m0s` is
 * "1h"). What is no such duration is given as it is.
 */
fun durationSaid(duration: String): String {
  val d = goDuration(duration) ?: return duration
  if (d.toDays() >= 1 && d == Duration.ofDays(d.toDays())) return ObjectFacts.age(d)
  return duration.trim().replace(Regex("(?<=[hm])0s$"), "").replace(Regex("(?<=h)0m$"), "")
}
