package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The CronJobs whose schedule came and started no run. */
object MissedRuns {
  private val CRON_JOBS = Listed("batch", "cronjobs")

  /** How long the controller may take to make the Job of a run that is due. */
  private val GRACE: Duration = Duration.ofMinutes(10)

  /** How long a run may last past the next ones before it looks stuck: some are meant to outlast their schedule. */
  internal val HELD: Duration = Duration.ofHours(6)

  private val MINUTE: Duration = Duration.ofMinutes(1)

  /**
   * [cronJob] when it missed a run by [now]; null while it runs as its schedule says, or when that
   * cannot be told. Its last run says in which zone the controller reads a schedule without one:
   * when that run is at none of the times read here, nothing is said. Runs due before its last
   * edit are not expected, as it may have been suspended until then.
   */
  fun of(cronJob: JsonObject, now: Instant): AttentionItem.MissedRuns? {
    if (cronJob.text("spec", "suspend") == "true") return null
    val schedule = CronSchedule.parse(cronJob.text("spec", "schedule") ?: return null, cronJob.text("spec", "timeZone")) ?: return null
    val last = instant(cronJob.text("status", "lastScheduleTime"))
    if (last != null && schedule.next(last.minus(MINUTE), MINUTE) != last) return null
    val from = maxOf(last ?: instant(cronJob.text("metadata", "creationTimestamp")) ?: return null, editedAt(cronJob) ?: Instant.EPOCH)
    val due = schedule.dueAfter(from, now) ?: return null
    // Without a run to tell the zone, the first one may be hours away from where it is read here.
    if (last == null && schedule.dueAfter(due, now) == null) return null
    if (Duration.between(due, now) < GRACE) return null
    val holding = if (cronJob.text("spec", "concurrencyPolicy") == "Forbid") cronJob.list("status", "active").firstOrNull().text("name") else null
    if (holding != null && last != null && Duration.between(last, now) < HELD) return null
    return AttentionItem.MissedRuns(cronJob.text("metadata", "namespace").orEmpty(), cronJob.text("metadata", "name").orEmpty(), last?.toString(), due.toString(), holding)
  }

  /**
   * Whether the controller starts a run of the suspended [cronJob] as soon as it is resumed: one came due since its last
   * run, or since it was made, and its `startingDeadlineSeconds`, if any, still lets it start.
   */
  fun atResume(cronJob: JsonObject, now: Instant): Boolean {
    val schedule = CronSchedule.parse(cronJob.text("spec", "schedule") ?: return false, cronJob.text("spec", "timeZone")) ?: return false
    val since = instant(cronJob.text("status", "lastScheduleTime")) ?: instant(cronJob.text("metadata", "creationTimestamp")) ?: return false
    val oldest = cronJob.text("spec", "startingDeadlineSeconds")?.toLongOrNull()?.let { now.minusSeconds(it) } ?: since
    return schedule.dueAfter(maxOf(since, oldest), now) != null
  }

  private fun CronSchedule.dueAfter(from: Instant, now: Instant): Instant? = if (from < now) next(from, Duration.between(from, now)) else null

  /** When a person or a tool last wrote [cronJob], from its managed fields; the controller only writes its status. */
  internal fun editedAt(cronJob: JsonObject): Instant? = cronJob.list("metadata", "managedFields").filter { it.text("subresource") == null }.mapNotNull { instant(it.text("time")) }.maxOrNull()

  private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** The CronJobs of the cluster of [kube] that missed a run, the first due first, then those whose runs do not end ([EndlessRuns]); none where the credentials may not list them. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem> =
    try {
      val cronJobs = kube.access
        .list(CRON_JOBS) { namespace -> kube.raw(KubeClient.collection("/apis/batch/v1", CRON_JOBS.resource, namespace) + "?resourceVersion=0").list("items").mapNotNull { it as? JsonObject } }
      cronJobs.mapNotNull { of(it, now) }.sortedBy { Instant.parse(it.due) } + cronJobs.mapNotNull { EndlessRuns.of(it, now) }
    } catch (_: ListRefusedException) {
      emptyList()
    }

  /** What [item] tells, on Now and on the page of the CronJob. */
  fun words(item: AttentionItem.MissedRuns, now: Instant): Txt {
    val missed = ObjectFacts.ago(Instant.parse(item.due), now)
    val lasted = item.since?.let { ObjectFacts.age(Duration.between(Instant.parse(it), now)) }
    return when {
      lasted == null -> txt(R.string.cron_never_ran, missed)
      item.holding != null -> txt(R.string.cron_held, item.holding, lasted)
      else -> txt(R.string.cron_no_run, lasted, missed)
    }
  }
}
