package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.CronSchedule
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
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

  /** The schedule in words ("Every day at 02:00 UTC", "Every 6 h") when it has a common shape ([CronSchedule.words]). */
  fun words(): Txt? {
    every?.let { return txt(R.string.cron_every, ObjectFacts.age(it)) }
    return CronSchedule.words(text)
  }

  companion object {
    /** How far [next] looks: past a month, a run is not worth telling. */
    private val LOOK_AHEAD: Duration = Duration.ofDays(32)

    /** The runs [period] looks over: enough to meet a weekend in a schedule of weekdays. */
    private const val RUNS = 8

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
