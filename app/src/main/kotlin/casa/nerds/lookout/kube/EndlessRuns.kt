package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The CronJobs whose runs start on time and do not end: no Job of theirs failed to tell of it. */
object EndlessRuns {
  /** The runs at once from which they pile up: two meet as soon as one takes a little longer. */
  private const val PILE = 3

  /** The runs in a row that the next one cut short from which none looks able to complete. */
  private const val CUT = 3

  /** The runs due for each one still there from which those look left behind: runs of uneven length pass each other too, less often. */
  private const val PASSED = 4

  /** How long the first may last while none after it completed: that may be the length of them all, as of a CronJob just made. */
  private val UNKNOWN: Duration = MissedRuns.HELD.multipliedBy(2)

  private val MINUTE: Duration = Duration.ofMinutes(1)

  /**
   * [cronJob] when its runs do not end as of [now]: they pile up where each starts beside the ones
   * before it (`Allow`), or the next takes the place of each (`Replace`). Under `Forbid` the run
   * that hangs keeps the next from starting, which [MissedRuns] tells.
   */
  fun of(cronJob: JsonObject, now: Instant): AttentionItem.EndlessRuns? {
    if (cronJob.text("spec", "suspend") == "true") return null
    val active = cronJob.list("status", "active").mapNotNull { it.text("name") }
    if (active.isEmpty()) return null
    val schedule = CronSchedule.parse(cronJob.text("spec", "schedule").orEmpty(), cronJob.text("spec", "timeZone"))
    val completed = instant(cronJob.text("status", "lastSuccessfulTime"))
    fun item(since: Instant?, replaced: Boolean) =
      AttentionItem.EndlessRuns(cronJob.text("metadata", "namespace").orEmpty(), cronJob.text("metadata", "name").orEmpty(), active.size, since?.toString(), replaced)
    return when (cronJob.text("spec", "concurrencyPolicy")) {
      "Forbid" -> null
      "Replace" -> item(completed, replaced = true).takeIf { schedule != null && cutShort(cronJob, schedule, completed) }
      else -> {
        val starts = active.mapNotNull(::scheduledAt).toSortedSet()
        val first = starts.firstOrNull() ?: return null
        val lasted = Duration.between(first, now)
        val hang =
          when {
            active.size < PILE || lasted < MissedRuns.HELD -> false
            completed == null || completed <= first -> lasted >= UNKNOWN
            // Some completed since the first started: by design they overlap, unless they stopped to or left these behind.
            else -> stopped(starts, completed, now) || schedule != null && passed(schedule, starts, instant(cronJob.text("status", "lastScheduleTime")))
          }
        item(first, replaced = false).takeIf { hang }
      }
    }
  }

  /** Whether the last [CUT] runs of [cronJob] before the one under way were due after one last [completed], none of them before its last edit. */
  private fun cutShort(cronJob: JsonObject, schedule: CronSchedule, completed: Instant?): Boolean {
    val last = instant(cronJob.text("status", "lastScheduleTime")) ?: return false
    // Its controller reads the schedule in a zone the cluster does not tell: its runs cannot be counted.
    if (schedule.next(last.minus(MINUTE), MINUTE) != last) return false
    // Its controller was away: the runs before this one were missed, no other took their place.
    if (startedLate(cronJob, last)) return false
    val from = maxOf(completed ?: instant(cronJob.text("metadata", "creationTimestamp")) ?: return false, MissedRuns.editedAt(cronJob) ?: Instant.EPOCH)
    return due(schedule, from, last).take(CUT + 1).count() > CUT
  }

  /** Whether the run due at [last] started well after: the controller of [cronJob] writes the status as it starts one, and back from an outage it starts the last that was due. */
  private fun startedLate(cronJob: JsonObject, last: Instant): Boolean {
    val written = cronJob.list("metadata", "managedFields").filter { it.text("subresource") == "status" }.mapNotNull { instant(it.text("time")) }.maxOrNull()
    return written != null && Duration.between(last, written) > MINUTE
  }

  /** Whether none of the runs that started after one last [completed] has, for long. */
  private fun stopped(starts: Set<Instant>, completed: Instant, now: Instant): Boolean = starts.count { it > completed } >= PILE && Duration.between(completed, now) >= MissedRuns.HELD

  /** Whether the runs still there, of [starts], are few among those due from the first of them to the [last]. */
  private fun passed(schedule: CronSchedule, starts: Set<Instant>, last: Instant?): Boolean {
    val few = starts.size * PASSED
    return due(schedule, starts.first(), last ?: starts.last()).take(few).count() == few
  }

  /** The runs due after [from], until [last]. */
  private fun due(schedule: CronSchedule, from: Instant, last: Instant): Sequence<Instant> {
    fun after(at: Instant) = if (at < last) schedule.next(at, Duration.between(at, last)) else null
    return generateSequence(after(from), ::after)
  }

  /** When the run [job] was due: its controller ends its name with the minute, counted from 1970. */
  private fun scheduledAt(job: String): Instant? = DUE.find(job)?.let { Instant.ofEpochSecond(it.groupValues[1].toLong() * 60) }

  private val DUE = Regex("-([0-9]{8})$")

  private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** What [item] tells, on Now and on the page of the CronJob. */
  fun words(item: AttentionItem.EndlessRuns, now: Instant): Txt {
    val lasted = item.since?.let { ObjectFacts.age(Duration.between(Instant.parse(it), now)) }
    return when {
      lasted == null -> txt(R.string.cron_never_completed)
      item.replaced -> txt(R.string.cron_replaced, lasted)
      else -> txt(R.string.cron_piled, item.running, lasted)
    }
  }
}
