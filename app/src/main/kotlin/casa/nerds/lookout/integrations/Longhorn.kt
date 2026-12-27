package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Conditions
import casa.nerds.lookout.kube.Conditions.condition
import casa.nerds.lookout.kube.Conditions.int
import casa.nerds.lookout.kube.Conditions.isTrue
import casa.nerds.lookout.kube.Conditions.namespace
import casa.nerds.lookout.kube.Conditions.time
import casa.nerds.lookout.kube.CronSchedule
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Longhorn: volumes with a copy on the disks of several machines. A Volume says how its data is,
 * its Replicas where the copies are, and its Engine, which writes to them all, how far one that is
 * rebuilt is. Its Nodes are the machines, with the disks it may use. A RecurringJob takes the
 * snapshots and backups of the volumes whose labels name it or one of its groups, by a CronJob of
 * the same name: a backup that fails is a failed Job, which Now tells as any other.
 */
object Longhorn {
  const val GROUP = "longhorn.io"
  const val DRIVER = "driver.longhorn.io"
  const val VOLUME = "Volume"
  const val VOLUMES = "volumes"
  const val REPLICA = "Replica"
  const val REPLICAS = "replicas"
  const val ENGINE = "Engine"
  const val ENGINES = "engines"
  const val NODE = "Node"
  const val NODES = "nodes"
  const val TARGET = "BackupTarget"
  const val TARGETS = "backuptargets"
  const val BACKUP = "Backup"
  const val BACKUPS = "backups"
  const val BACKUP_VOLUME = "BackupVolume"
  const val BACKUP_VOLUMES = "backupvolumes"
  const val JOB = "RecurringJob"
  const val JOBS = "recurringjobs"

  /** What stands before the name of a recurring job, or of a group of them, in a label of a volume. */
  private const val OF_JOB = "recurring-job.longhorn.io/"
  private const val OF_GROUP = "recurring-job-group.longhorn.io/"

  /** The label under which Longhorn deletes a backup in the cluster alone, and leaves it in its store. */
  const val KEPT_IN_STORE = "longhorn.io/delete-custom-resource-only"

  /** The label by which a Replica or an Engine names its Volume. */
  const val OF_VOLUME = "longhornvolume"

  /** A machine that restarts brings its copies back: Longhorn waits 10 min for it before it makes others, which takes a while. */
  private val SHORT_GRACE: Duration = Duration.ofMinutes(30)

  /** What stands before the reason in the message of a disk: "Disk default-disk-1(/var/lib/longhorn/) on node worker-1 is not ready: ". */
  private const val NOT_READY = " is not ready: "

  /** How the data of a volume is, and [why] when it is not well; [trouble] is a [Reason] once a person should look, [since] when that is known. */
  data class Standing(val said: Txt?, val why: Txt? = null, val health: PageHealth? = null, val trouble: String? = null, val since: Instant? = null)

  fun standing(volume: JsonObject, now: Instant): Standing {
    val restore = volume.condition("Restore")
    val standby = volume.text("status", "isStandby") == "true"
    val retried = restore.takeIf { it.isTrue() }.text("message")?.ifEmpty { null }?.let(::raw)
    val unplaced = unplaced(volume)
    val robustness = volume.text("status", "robustness")
    return when {
      robustness == "faulted" -> Standing(txt(R.string.lh_lost), txt(if (restore.text("reason") == "RestoreFailure") R.string.lh_restore_failed else R.string.lh_lost_why), PageHealth.FAIL, Reason.FAILING)
      restore.isTrue() && !standby -> Standing(txt(R.string.lh_restoring), retried, if (retried == null) PageHealth.PENDING else PageHealth.WARN)
      robustness == "degraded" -> {
        val since = time(volume.at("status", "lastDegradedAt"))
        val lasts = unplaced != null || since == null || Duration.between(since, now) >= SHORT_GRACE
        Standing(txt(R.string.lh_short, asked(volume)), unplaced, if (lasts) PageHealth.WARN else PageHealth.PENDING, Reason.DEGRADED.takeIf { lasts && !Conditions.settingUp(volume, now) }, since)
      }
      robustness == "healthy" -> Standing(txt(if (standby) R.string.lh_standby else R.string.state_healthy), retried, if (retried == null) null else PageHealth.WARN)
      unplaced != null -> Standing(txt(R.string.lh_unplaced), unplaced, PageHealth.WARN, Reason.DEGRADED.takeUnless { Conditions.settingUp(volume, now) })
      volume.text("status", "state") == "detached" -> Standing(txt(R.string.lh_detached))
      else -> Standing(null)
    }
  }

  /**
   * Why a copy of [volume] finds no disk; null when each has one. The copy that "best-effort" data
   * locality wants on the machine that uses the volume comes on top of those asked for: that it has
   * no place there says nothing of the others.
   */
  private fun unplaced(volume: JsonObject): Txt? {
    val placed = volume.condition("Scheduled")
    if (placed.text("status") != "False") return null
    if (placed.text("reason") == "LocalReplicaSchedulingFailure" && volume.text("spec", "dataLocality") == "best-effort") return null
    return placed.text("message")?.ifEmpty { null }?.let { txt(R.string.lh_no_place_why, it) } ?: txt(R.string.lh_no_place)
  }

  /** How many copies [volume] is to have. */
  private fun asked(volume: JsonObject): Int = volume.at("spec").int("numberOfReplicas") ?: 0

  /** The claim [volume] is for, as namespace and name; null for one no claim holds any more. */
  fun claim(volume: JsonObject): Pair<String, String>? {
    val held = volume.at("status", "kubernetesStatus")
    val name = held.text("pvcName")?.ifEmpty { null } ?: return null
    val namespace = held.text("namespace")?.ifEmpty { null } ?: return null
    return if (held.text("lastPVCRefAt").isNullOrEmpty()) namespace to name else null
  }

  /** What the page of a claim or of its volume says of the [volume] of Longhorn under it. */
  fun under(volume: JsonObject, now: Instant): Entry {
    val at = standing(volume, now)
    val copies = asked(volume).takeIf { it > 0 && at.health == null && volume.text("status", "robustness") == "healthy" }?.let { plural(R.plurals.lh_copies, it, it) }
    return Entry(
      volume.text("metadata", "name").orEmpty(),
      listOfNotNull(at.said, copies, at.why).takeIf { it.isNotEmpty() }?.joined(" · "),
      ok =
        when (at.health) {
          PageHealth.FAIL -> false
          PageHealth.PENDING -> null
          else -> true
        },
      target = Ref(VOLUME, volume.namespace(), volume.text("metadata", "name").orEmpty(), GROUP),
      look = at.health == PageHealth.WARN,
    )
  }

  /** A volume: how its data is, where each copy is, when it was last put in the backup store, and which of the recurring [jobs] take it. Its [replicas] and the [jobs] are null when they could not be read. */
  fun volume(obj: JsonObject, now: Instant, replicas: List<JsonObject>? = null, engine: JsonObject? = null, jobs: List<JsonObject>? = null): KindPage {
    val at = standing(obj, now)
    val copies = replicas.orEmpty().sortedBy { it.text("spec", "nodeID").orEmpty() }.map { copy(it, engine, now) }
    val taken = obj.text("status", "actualSize")?.takeIf { it != "0" }
    val machine = obj.text("status", "currentNodeID")?.ifEmpty { null }
    return KindPage(
      listOfNotNull(
        asked(obj).takeIf { it > 0 && copies.isNotEmpty() }?.let { stat(txt(R.string.lh_of, copies.count { c -> c.ok == true }, it), R.string.stat_lh_copies) },
        obj.text("spec", "size")?.let { stat(KindPages.bytes(it), R.string.stat_size) },
      ),
      listOfNotNull(
        taken?.let { row(R.string.label_lh_taken, KindPages.bytes(it)) },
        row(R.string.label_velero_last_backup, time(obj.at("status", "lastBackupAt"))?.let { ObjectFacts.moment(it, now) } ?: txt(R.string.lh_no_backup)),
      ),
      headline = at.said,
      problem = at.why,
      health = at.health,
      links =
        listOfNotNull(
          claim(obj)?.let { (namespace, name) -> txt(R.string.link_claim) to Ref("PersistentVolumeClaim", namespace, name) },
          machine?.let { txt(R.string.link_node) to Ref("Node", null, it) },
        ),
      lists =
        listOf(
          EntryList("copies", txt(R.string.list_lh_copies), copies, empty = if (replicas == null) null else txt(R.string.lh_no_copy), unread = if (replicas == null) listOf(REPLICA) else emptyList()),
          EntryList(
            "jobs",
            txt(R.string.list_lh_jobs),
            jobs.orEmpty().filter { takes(it, obj) }.sortedBy { it.text("metadata", "name").orEmpty() }.map(::planned),
            empty = if (jobs == null) null else txt(R.string.lh_no_job),
            unread = if (jobs == null) listOf(JOB) else emptyList(),
          ),
        ),
    )
  }

  /** Whether a label of [volume] names the recurring [job], or a group it is in. */
  private fun takes(job: JsonObject, volume: JsonObject): Boolean {
    val groups = job.list("spec", "groups").mapNotNull { it.text() }.map { OF_GROUP + it }
    return (groups + (OF_JOB + job.text("metadata", "name").orEmpty())).any { volume.text("metadata", "labels", it) == "enabled" }
  }

  /** What a recurring [job] does, as its task is written for one this code does not know. */
  private fun task(job: JsonObject): Txt? =
    when (val written = job.text("spec", "task").orEmpty()) {
      "" -> null
      in BACKUPS_TAKEN -> txt(R.string.lh_job_backup)
      "snapshot", "snapshot-force-create" -> txt(R.string.lh_job_snapshot)
      "snapshot-cleanup" -> txt(R.string.lh_job_cleanup)
      "snapshot-delete" -> txt(R.string.lh_job_delete)
      "filesystem-trim" -> txt(R.string.lh_job_trim)
      SYSTEM_BACKUP -> txt(R.string.lh_job_system)
      else -> raw(written)
    }

  private val BACKUPS_TAKEN = setOf("backup", "backup-force-create")

  /** The task that saves the objects of Longhorn, and no volume. */
  private const val SYSTEM_BACKUP = "system-backup"

  /** The tasks that keep nothing of their own, whatever their spec says. */
  private val KEEP_NOTHING = setOf("snapshot-cleanup", "filesystem-trim")

  /** What a recurring [job] leaves of the snapshots or backups it took of a volume. */
  private fun keeps(job: JsonObject): Txt? {
    val spec = job.at("spec")
    if (spec.text("task") in KEEP_NOTHING) return null
    if (spec.text("retentionPolicy") == "age-based") return spec.text("retainAge")?.let { txt(R.string.lh_keeps_age, durationSaid(it)) }
    return spec.int("retain")?.takeIf { it > 0 }?.let { plural(R.plurals.lh_keeps, it, it) }
  }

  /** A recurring [job] on the page of a volume it takes. */
  private fun planned(job: JsonObject): Entry {
    val name = job.text("metadata", "name").orEmpty()
    val cron = job.text("spec", "cron")?.ifEmpty { null }
    val schedule = cron?.let { CronSchedule.words(it) ?: raw(it) }
    return Entry(name, listOfNotNull(task(job), schedule).takeIf { it.isNotEmpty() }?.joined(" · "), target = Ref(JOB, job.namespace(), name, GROUP))
  }

  /**
   * A recurring job: what it does, when, what it keeps, and the volumes it takes, those it never
   * backed up first, then the oldest backup. Its runs are those of its CronJob. The [volumes] are
   * null when they could not be read.
   */
  fun job(obj: JsonObject, now: Instant, volumes: List<JsonObject>? = null): KindPage {
    val name = obj.text("metadata", "name").orEmpty()
    val backsUp = obj.text("spec", "task") in BACKUPS_TAKEN
    val taken = volumes.orEmpty().filter { takes(obj, it) }.sortedWith(compareBy({ if (backsUp) time(it.at("status", "lastBackupAt")) ?: Instant.MIN else null }, ::called))
    return KindPage(
      rows =
        listOfNotNull(
          task(obj)?.let { row(R.string.label_lh_task, it) },
          obj.text("spec", "cron")?.ifEmpty { null }?.let { row(R.string.label_schedule, listOfNotNull(CronSchedule.words(it), raw(it)).joined(" · ")) },
          keeps(obj)?.let { row(R.string.label_kopiur_retention, it) },
          obj.list("spec", "groups").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_lh_groups, it.joinToString()) },
        ),
      links = listOf(txt(R.string.link_cronjob) to Ref("CronJob", obj.namespace(), name)),
      lists =
        if (obj.text("spec", "task") == SYSTEM_BACKUP) emptyList()
        else
          listOf(
            EntryList(
              "volumes",
              txt(R.string.list_velero_volumes),
              taken.map { covered(it, backsUp, now) },
              empty = if (volumes == null) null else txt(R.string.lh_no_volume),
              unread = if (volumes == null) listOf(VOLUME) else emptyList(),
            )
          ),
    )
  }

  /** A volume goes by its claim: its own name is the uid of that. */
  private fun called(volume: JsonObject): String = claim(volume)?.let { (namespace, name) -> "$namespace/$name" } ?: volume.text("metadata", "name").orEmpty()

  private fun covered(volume: JsonObject, backsUp: Boolean, now: Instant): Entry {
    val last = time(volume.at("status", "lastBackupAt"))?.let { txt(R.string.lh_last_backup, ObjectFacts.ago(it, now)) } ?: txt(R.string.lh_never_backed_up)
    val said = listOfNotNull(last.takeIf { backsUp }, txt(R.string.lh_detached).takeIf { volume.text("status", "state") == "detached" })
    return Entry(called(volume), said.takeIf { it.isNotEmpty() }?.joined(" · "), target = Ref(VOLUME, volume.namespace(), volume.text("metadata", "name").orEmpty(), GROUP))
  }

  /** One copy: the machine it is on, and how it is. The [engine] tells one it writes to while it is rebuilt ("WO", write only). */
  private fun copy(replica: JsonObject, engine: JsonObject?, now: Instant): Entry {
    val name = replica.text("metadata", "name").orEmpty()
    val machine = replica.text("spec", "nodeID")?.ifEmpty { null } ?: return Entry(name, txt(R.string.lh_no_place), look = true)
    val failed = time(replica.at("spec", "failedAt"))
    val rebuilt = engine.text("status", "replicaModeMap", name) == "WO" || replica.text("spec", "healthyAt").isNullOrEmpty()
    val path = replica.text("spec", "diskPath")?.ifEmpty { null }?.let(::raw)
    val said =
      when {
        failed != null -> txt(R.string.lh_copy_failed, ObjectFacts.ago(failed, now))
        rebuilt -> progress(name, engine)?.let { txt(R.string.lh_copy_rebuilt_at, it) } ?: txt(R.string.lh_copy_rebuilt)
        else -> null
      }
    return Entry(machine, listOfNotNull(said, path).takeIf { it.isNotEmpty() }?.joined(" · "), ok = if (failed != null) false else if (rebuilt) null else true, target = Ref(NODE, replica.namespace(), machine, GROUP))
  }

  /** How far the copy [name] is rebuilt, in percent: the [engine] tells it by the address of the copy. */
  private fun progress(name: String, engine: JsonObject?): Int? {
    val address = engine.text("status", "currentReplicaAddressMap", name)?.ifEmpty { null } ?: return null
    val rebuilds = engine.at("status", "rebuildStatus") as? JsonObject ?: return null
    return rebuilds.entries.firstOrNull { (at, _) -> at.endsWith(address) }?.value?.takeIf { it.text("isRebuilding") == "true" }?.int("progress")
  }

  /** A disk of a machine: what its spec asks and what Longhorn finds there. */
  private class Disk(val spec: JsonElement?, val status: JsonElement?) {
    val path: String = (spec.text("path") ?: status.text("diskPath")).orEmpty()
    val closed = spec.text("allowScheduling") == "false"

    private fun condition(type: String): JsonElement? = status.list("conditions").firstOrNull { it.text("type") == type }

    /** Since when Longhorn cannot use it, and why; null while it can. */
    val broken: JsonElement? = condition("Ready")?.takeIf { it.text("status") == "False" }

    /** Why it takes no new copy though it is open to them: too little is left on it. */
    val full: JsonElement? = condition("Schedulable")?.takeIf { it.text("status") == "False" && it.text("reason") == "DiskPressure" && !closed }
  }

  private fun disks(node: JsonObject): List<Disk> {
    val asked = node.at("spec", "disks") as? JsonObject
    val found = node.at("status", "diskStatus") as? JsonObject
    return (asked?.keys.orEmpty() + found?.keys.orEmpty()).map { Disk(asked?.get(it), found?.get(it)) }.sortedBy { it.path }
  }

  private fun why(broken: JsonElement): String? = broken.text("message")?.substringAfter(NOT_READY)?.trim()?.ifEmpty { null }

  /** The disks of [node] that Longhorn cannot use for longer than [grace], while the machine itself is fine: by path, with why. */
  fun broken(node: JsonObject, now: Instant, grace: Duration): List<Pair<String, String?>> {
    if (!node.condition("Ready").isTrue()) return emptyList()
    return disks(node).mapNotNull { disk ->
      val broken = disk.broken ?: return@mapNotNull null
      val since = time(broken.at("lastTransitionTime"))
      if (since != null && Duration.between(since, now) < grace) null else disk.path to why(broken)
    }
  }

  /** A machine of Longhorn: whether it takes copies, and how full each disk is. */
  fun node(obj: JsonObject): KindPage {
    val name = obj.text("metadata", "name").orEmpty()
    val ready = obj.condition("Ready")
    val down = ready.text("status") == "False"
    val disks = disks(obj)
    val broken = !down && disks.any { it.broken != null }
    return KindPage(
      listTitle = txt(R.string.machine_disks),
      entries = disks.map { disk(it, down) },
      headline = if (down) txt(R.string.lh_node_down) else if (broken) txt(R.string.lh_node_disk) else null,
      problem = if (down) ready.text("message")?.ifEmpty { null }?.let(::raw) else null,
      health = if (down) PageHealth.FAIL else if (broken) PageHealth.WARN else null,
      links = listOf(txt(R.string.link_node) to Ref("Node", null, name)),
      empty = txt(R.string.lh_no_disk),
      stopped = if (obj.text("spec", "evictionRequested") == "true") txt(R.string.lh_leaves) else if (obj.text("spec", "allowScheduling") == "false") txt(R.string.lh_node_closed) else null,
    )
  }

  /** What is free on a [disk] and how many copies it holds; its own trouble is that of its machine when that is [down]. */
  private fun disk(disk: Disk, down: Boolean): Entry {
    val size = disk.status.text("storageMaximum")?.takeIf { it != "0" }
    val room = size?.let { txt(R.string.lh_disk_free, KindPages.bytes(disk.status.text("storageAvailable") ?: "0"), KindPages.bytes(it)) }
    val copies = (disk.status.at("scheduledReplica") as? JsonObject)?.size?.takeIf { it > 0 }?.let { plural(R.plurals.lh_copies, it, it) }
    val word =
      when {
        disk.spec.text("evictionRequested") == "true" -> txt(R.string.lh_leaves)
        disk.closed -> txt(R.string.lh_disk_closed)
        disk.full != null -> txt(R.string.lh_disk_full)
        else -> null
      }
    val broken = disk.broken?.takeUnless { down }
    return Entry(
      disk.path,
      listOfNotNull(room, copies, word).takeIf { it.isNotEmpty() }?.joined(" · "),
      ok = disk.broken == null,
      lines = broken?.let(::why)?.let(::raw),
      look = disk.broken == null && disk.full != null,
    )
  }

  /** Why the backup store [target] does not answer; null when it does, or when none is set. */
  fun unreached(target: JsonObject): JsonElement? = if (address(target) == null) null else target.condition("Unavailable")?.takeIf { it.isTrue() }

  private fun address(target: JsonObject): String? = target.text("spec", "backupTargetURL")?.ifEmpty { null }

  /** Where backups go. */
  fun target(obj: JsonObject, now: Instant): KindPage {
    val address = address(obj)
    val unreached = unreached(obj)
    return KindPage(
      rows =
        listOfNotNull(
          address?.let { row(R.string.label_address, it) },
          time(obj.at("status", "lastSyncedAt"))?.let { row(R.string.label_lh_read, ObjectFacts.moment(it, now)) },
        ),
      headline = txt(if (address == null) R.string.lh_store_none else if (unreached != null) R.string.state_no_answer else R.string.state_answers),
      problem = unreached.text("message")?.ifEmpty { null }?.let(::raw),
      health = if (unreached != null) PageHealth.FAIL else null,
      links = listOfNotNull(obj.text("spec", "credentialSecret")?.ifEmpty { null }?.let { txt(R.string.link_secret) to Ref("Secret", obj.namespace(), it) }),
    )
  }

  /** A backup: whether it is whole, of what, and where it is. */
  fun backup(obj: JsonObject, now: Instant): KindPage {
    val status = obj.at("status")
    val (said, health) =
      when (status.text("state").orEmpty()) {
        "Completed" -> txt(R.string.lh_backup_done) to null
        "Error" -> txt(R.string.lh_backup_failed) to PageHealth.FAIL
        "InProgress" -> txt(R.string.lh_backup_runs, status.int("progress") ?: 0) to PageHealth.PENDING
        "", "Pending" -> txt(R.string.lh_backup_waits) to PageHealth.PENDING
        "Unknown" -> txt(R.string.lh_backup_unknown) to PageHealth.WARN
        else -> null to null
      }
    return KindPage(
      listOfNotNull(size(status, "size")?.let { stat(it, R.string.stat_size) }, size(status, "newlyUploadDataSize")?.let { stat(it, R.string.stat_lh_sent) }),
      listOfNotNull(
        status.text("volumeName")?.ifEmpty { null }?.let { row(R.string.label_lh_volume, it) },
        time(status.at("snapshotCreatedAt"))?.let { row(R.string.label_lh_taken_at, ObjectFacts.moment(it, now)) },
      ),
      headline = said,
      problem = status.text("error")?.ifEmpty { null }?.let(::raw),
      health = health,
      links = listOfNotNull(status.text("backupTargetName")?.ifEmpty { null }?.let { txt(R.string.link_es_store) to Ref(TARGET, obj.namespace(), it, GROUP) }),
    )
  }

  private fun size(status: JsonElement?, key: String): String? = status.text(key)?.takeIf { it.isNotEmpty() && it != "0" }?.let(KindPages::bytes)
}
