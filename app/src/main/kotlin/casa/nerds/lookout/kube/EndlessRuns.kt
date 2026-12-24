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

  /** The runs due in a row without one that completed from which each is cut short by the next. */
  private const val CUT = 3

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
        val piled = active.size >= PILE && Duration.between(first, now) >= MissedRuns.HELD
        // Runs of some hours that overlap by design: each is still there, and the ones before them completed.
        val byDesign = completed != null && completed > first && (schedule == null || inARow(schedule, starts))
        item(first, replaced = false).takeIf { piled && !byDesign }
      }
    }
  }

  /** Whether the last [CUT] runs of [cronJob] were due after one last [completed], none of them before its last edit. */
  private fun cutShort(cronJob: JsonObject, schedule: CronSchedule, completed: Instant?): Boolean {
    val last = instant(cronJob.text("status", "lastScheduleTime")) ?: return false
    // Its controller reads the schedule in a zone the cluster does not tell: its runs cannot be counted.
    if (schedule.next(last.minus(MINUTE), MINUTE) != last) return false
    val from = maxOf(completed ?: instant(cronJob.text("metadata", "creationTimestamp")) ?: return false, MissedRuns.editedAt(cronJob) ?: Instant.EPOCH)
    return due(schedule, from, last).take(CUT).count() == CUT
  }

  /** Whether [starts] are runs due one after the other: none between the first and the last has ended. */
  private fun inARow(schedule: CronSchedule, starts: Set<Instant>): Boolean = due(schedule, starts.first(), starts.last()).all { it in starts }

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
