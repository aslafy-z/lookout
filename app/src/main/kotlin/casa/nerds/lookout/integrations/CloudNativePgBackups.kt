package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.CronSchedule
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The backups of CloudNativePG's databases: what plans them, how they went, and what is wrong with them. */
object CloudNativePgBackups {
  const val SCHEDULE = "ScheduledBackup"
  const val SCHEDULES = "scheduledbackups"
  const val BACKUPS = "backups"

  /** The label of a Backup that names the ScheduledBackup it was made by. */
  const val SCHEDULE_LABEL = "cnpg.io/scheduled-backup"

  /** The label of a Backup or a claim that names its Cluster. */
  const val CLUSTER_LABEL = "cnpg.io/cluster"

  /** Schedules left alone for less than this are being worked on. */
  val GRACE: Duration = Duration.ofDays(1)

  /** Far enough for the runs of a yearly schedule. */
  private val YEARS: Duration = Duration.ofDays(3 * 366L)

  /** The schedules of the Cluster [obj] among [all], those of its namespace or of the whole cluster. */
  fun schedulesOf(obj: JsonObject, all: List<JsonObject>): List<JsonObject> =
    all.filter { it.namespace() == obj.namespace() && it.text("spec", "cluster", "name") == obj.text("metadata", "name") }

  /** The fields of a Backup that say how [cluster] is backed up, by what it is set for itself; null when it is set for none. */
  fun way(cluster: JsonObject): JsonObject? {
    val archiver = cluster.list("spec", "plugins").firstOrNull { it.text("isWALArchiver") == "true" && it.text("enabled") != "false" }?.text("name")
    val method =
      when {
        archiver != null -> "plugin"
        cluster.at("spec", "backup", "volumeSnapshot") != null -> "volumeSnapshot"
        cluster.at("spec", "backup", "barmanObjectStore") != null -> "barmanObjectStore"
        else -> return null
      }
    return buildJsonObject {
      put("method", method)
      archiver?.let { putJsonObject("pluginConfiguration") { put("name", it) } }
    }
  }

  fun suspended(schedule: JsonObject): Boolean = schedule.text("spec", "suspend") == "true"

  /** When the newest of [backups] that succeeded ended. */
  fun succeeded(backups: List<JsonObject>): Instant? = backups.filter { it.text("status", "phase") == "completed" }.mapNotNull(::endOf).maxOrNull()

  private fun endOf(backup: JsonObject): Instant? = time(backup.at("status", "stoppedAt")) ?: time(backup.at("status", "startedAt")) ?: time(backup.at("metadata", "creationTimestamp"))

  /** [schedule] as the five fields [CronSchedule] reads: the operator's has the seconds first, and may leave the day of the week out. */
  internal fun cron(schedule: String): String {
    val fields = schedule.trim().split(Regex("\\s+"))
    return when (fields.size) {
      6 -> fields.drop(1)
      5 -> fields.drop(1) + "*"
      else -> fields
    }.joinToString(" ")
  }

  /**
   * Why the backups of the Cluster [obj] need a person: the last one failed, whatever the way it
   * is made, or its [schedules] make none any more: all are suspended, or have missed two runs,
   * for over [GRACE]. A Cluster without a schedule may be backed up from elsewhere: its page
   * says so, and it is no trouble. Nor is a failure in the past of one no longer set for any backup.
   */
  fun trouble(obj: JsonObject, schedules: List<JsonObject>, now: Instant): Trouble? {
    if (schedules.isEmpty() && way(obj) == null) return null
    failure(obj, now)?.let { return Trouble(it, failing = false) }
    return if (schedules.isEmpty()) null else stopped(schedules, now)
  }

  /** That [schedules], one at least, make no backup any more; null while one of them does. */
  private fun stopped(schedules: List<JsonObject>, now: Instant): Trouble? {
    val lasts = schedules.map { idleSince(it, now) ?: return null }
    val last = lasts.max()
    val asked = schedules.any { it.at("status", "lastScheduleTime") != null }
    val since = ObjectFacts.ago(last, now)
    val paused = schedules.all(::suspended)
    return Trouble(
      when {
        paused && asked -> txt(R.string.intg_backups_suspended, since)
        paused -> txt(R.string.intg_backups_suspended_new)
        asked -> txt(R.string.intg_backups_missed, since)
        else -> txt(R.string.intg_backups_missed_new)
      },
      failing = false,
    )
  }

  /**
   * How the last backup of the Cluster [obj] failed; null when it succeeded, runs or is not told.
   * The condition tells of every way to make one. Without it, the dates of the status do, which
   * are only of the backups set in the cluster itself: once they moved to a plugin, they are out of date.
   */
  private fun failure(obj: JsonObject, now: Instant): Txt? {
    val failed = time(obj.at("status", "lastFailedBackup"))
    val condition = obj.condition("LastBackupSucceeded")
    if (condition != null) {
      if (condition.text("status") != "False" || condition.text("reason") != "LastBackupFailed") return null
      val at = failed ?: time(condition.at("lastTransitionTime"))
      val said = at?.let { txt(R.string.intg_last_backup_failed, ObjectFacts.ago(it, now)) } ?: txt(R.string.intg_last_backup_failed_undated)
      return said + condition.text("message")?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
    }
    if (failed == null || obj.at("spec", "backup") == null) return null
    val succeeded = time(obj.at("status", "lastSuccessfulBackup"))
    return if (succeeded == null || failed > succeeded) txt(R.string.intg_last_backup_failed, ObjectFacts.ago(failed, now)) else null
  }

  /** The last run of [schedule] when it makes none any more, or its creation when it never ran; null while it runs, or when its cron does not read. */
  private fun idleSince(schedule: JsonObject, now: Instant): Instant? {
    val last = time(schedule.at("status", "lastScheduleTime")) ?: time(schedule.at("metadata", "creationTimestamp")) ?: return null
    if (Duration.between(last, now) < GRACE) return null
    if (suspended(schedule)) return last
    val cron = CronSchedule.parse(cron(schedule.text("spec", "schedule").orEmpty())) ?: return null
    val second = cron.next(last, YEARS)?.let { cron.next(it, YEARS) } ?: return null
    return last.takeIf { second < now }
  }

  /** When [schedule] runs next, as the operator worked it out, else by its cron; null for a suspended one. */
  fun nextRun(schedule: JsonObject, now: Instant): Instant? =
    if (suspended(schedule)) null else time(schedule.at("status", "nextScheduleTime")) ?: CronSchedule.parse(cron(schedule.text("spec", "schedule").orEmpty()))?.next(now, YEARS)

  /**
   * The next backup of each of [schedules] within [within] of [now], the soonest first, for
   * "Coming up". A run that is due already is not told.
   */
  fun runsAhead(schedules: List<JsonObject>, now: Instant, within: Duration = QuietNow.RUN_AHEAD): List<ComingUp.Run> =
    schedules
      .mapNotNull { s ->
        val at = nextRun(s, now)?.takeIf { it.isAfter(now) && !it.isAfter(now.plus(within)) } ?: return@mapNotNull null
        ComingUp.Run(SCHEDULE, s.namespace().orEmpty(), s.text("metadata", "name").orEmpty(), at, CloudNativePgPages.GROUP)
      }
      .sortedWith(compareBy({ it.at }, { it.namespace }, { it.name }))

  /** A ScheduledBackup: when it runs, next and last, of which Cluster, how, and the [backups] it made, the newest first; null when they are not read. */
  fun schedule(obj: JsonObject, backups: List<JsonObject>?, now: Instant): KindPage {
    val suspended = suspended(obj)
    val next = nextRun(obj, now)
    val last = time(obj.at("status", "lastScheduleTime"))
    val trouble = if (suspended) null else stopped(listOf(obj), now)
    val written = obj.text("spec", "schedule").orEmpty()
    val cluster = obj.text("spec", "cluster", "name")
    return KindPage(
      stats =
        listOfNotNull(
          when {
            suspended -> stat(txt(R.string.kopiur_suspended), R.string.stat_velero_next_run)
            next == null -> null
            else -> stat(if (next.isAfter(now)) raw(ObjectFacts.age(Duration.between(now, next))) else txt(R.string.time_now), R.string.stat_velero_next_run)
          },
          stat(last?.let { ObjectFacts.ago(it, now) } ?: txt(R.string.word_never), R.string.stat_velero_last_backup, trouble != null),
          obj.text("spec", "method")?.let { stat(it, R.string.stat_method) },
        ),
      rows =
        listOfNotNull(
          row(R.string.label_velero_cron, listOfNotNull(raw(written), CronSchedule.words(cron(written))).joined(" · ")),
          next?.takeIf { it.isAfter(now) }?.let { row(R.string.label_velero_next_run, clockOf(it, now)) },
          last?.let { row(R.string.label_velero_last_backup, clockOf(it, now)) },
          obj.text("spec", "target")?.let { row(R.string.label_target, it) },
        ),
      headline = txt(if (suspended) R.string.kopiur_schedule_suspended else if (trouble != null) R.string.velero_schedule_needs_look else R.string.velero_schedule_enabled),
      problem = trouble?.message,
      health = trouble?.health,
      stopped = txt(R.string.kopiur_schedule_suspended).takeIf { suspended },
      links = listOfNotNull(cluster?.let { txt(R.string.link_cluster) to Ref("Cluster", obj.namespace(), it, CloudNativePgPages.GROUP) }),
      lists = listOfNotNull(backups?.takeIf { it.isNotEmpty() }?.let { kept(it, now) }),
    )
  }

  /** The schedules of a Cluster in one line, each in words when it has some; "none" without any. */
  fun planned(schedules: List<JsonObject>): Txt =
    schedules
      .map { s ->
        val text = s.text("spec", "schedule").orEmpty()
        listOfNotNull(CronSchedule.words(cron(text)) ?: raw(text), if (suspended(s)) txt(R.string.velero_paused) else null).joined(" · ")
      }
      .ifEmpty { listOf(txt(R.string.word_none)) }
      .joined("\n")

  /** The [backups] of a Cluster, the newest first. */
  fun kept(backups: List<JsonObject>, now: Instant): EntryList =
    EntryList(
      BACKUPS,
      txt(R.string.list_velero_backups),
      backups
        .sortedByDescending { endOf(it) ?: Instant.MIN }
        .map { b ->
          val phase = b.text("status", "phase")
          val name = b.text("metadata", "name").orEmpty()
          Entry(
            name,
            listOfNotNull(phase?.let(::raw) ?: txt(R.string.state_pending), endOf(b)?.let { ObjectFacts.ago(it, now) }).joined(" · "),
            ok = when (phase) {
              "completed" -> true
              "failed", "walArchivingFailing", "invalid backup definition" -> false
              else -> null
            },
            target = Ref("Backup", b.namespace(), name, CloudNativePgPages.GROUP),
          )
        },
    )
}
