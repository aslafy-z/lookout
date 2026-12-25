package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.WriteEnd
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.countStat
import casa.nerds.lookout.kube.failedCountStat
import casa.nerds.lookout.kube.startedRow
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Designed pages for the kinds of Velero (`velero.io`), and what of them needs a person. Each
 * reads one object's JSON, with the objects around it a page lists: the volumes of a backup or
 * of a restore, the backups of a schedule.
 */
object VeleroPages {
  const val GROUP = "velero.io"

  /** Velero labels what it makes for a backup, a restore or a schedule with its name. */
  const val SCHEDULE_LABEL = "velero.io/schedule-name"
  const val BACKUP_LABEL = "velero.io/backup-name"
  const val RESTORE_LABEL = "velero.io/restore-name"
  const val BACKUP_UID_LABEL = "velero.io/backup-uid"

  /** A failed backup older than this is told by its schedule, not on its own. */
  val FAILED_RECENT: Duration = Duration.ofDays(1)

  /** A restore that runs longer than this is held by something. */
  val RESTORE_STUCK: Duration = Duration.ofHours(6)

  /** A schedule with no backup for this many of its periods is late. */
  const val LATE_PERIODS = 2L

  /** An object this young is still being validated. */
  private val SETUP_GRACE: Duration = Duration.ofMinutes(5)

  /** The phases of a backup that went wrong, the worst first. */
  private val BACKUP_FAILED = listOf("Failed", "FailedValidation", "PartiallyFailed")

  /** The phases of a backup or a restore that has ended. */
  private val ENDED = setOf("Completed", "PartiallyFailed", "Failed", "FailedValidation")

  /** The namespaces a page links to. */
  private const val NAMESPACES = 5

  /** The objects of Velero a page lists, read beside the object: see [related]. The [backups] are null when they could not be read. */
  data class Related(val volumes: List<JsonObject> = emptyList(), val backups: List<JsonObject>? = emptyList())

  /**
   * The page of [kind], or null when Lookout has none for it. [related] holds what [related] asked
   * to read for it, and [now] dates ages and the next run. Each headline words the phase.
   */
  fun of(kind: String, obj: JsonObject, now: Instant, related: Related = Related()): KindPage? =
    when (kind) {
      "Backup" -> backup(obj, related.volumes, now)
      "Restore" -> restore(obj, related.volumes, now)
      "Schedule" -> schedule(obj, related.backups, now)
      "BackupStorageLocation" -> location(obj, now)
      "VolumeSnapshotLocation" -> snapshotLocation(obj)
      "BackupRepository" -> repository(obj, now)
      "PodVolumeBackup", "PodVolumeRestore", "DataUpload", "DataDownload" -> volume(kind, obj, now)
      else -> null
    }?.copy(phaseTold = true)

  /**
   * What a page of [kind] lists beside the object, as list paths under the namespace's
   * collection of each kind with a label selector: the volumes of a backup (PodVolumeBackups,
   * DataUploads) or a restore (PodVolumeRestores, DataDownloads), the backups of a schedule.
   * Each pairs the kind with its plural and selector.
   */
  fun related(kind: String, name: String): List<Triple<String, String, String>> =
    when (kind) {
      "Backup" -> listOf(Triple("PodVolumeBackup", "podvolumebackups", "$BACKUP_LABEL=${labelValue(name)}"), Triple("DataUpload", "datauploads", "$BACKUP_LABEL=${labelValue(name)}"))
      "Restore" -> listOf(Triple("PodVolumeRestore", "podvolumerestores", "$RESTORE_LABEL=${labelValue(name)}"), Triple("DataDownload", "datadownloads", "$RESTORE_LABEL=${labelValue(name)}"))
      "Schedule" -> listOf(Triple("Backup", "backups", "$SCHEDULE_LABEL=${labelValue(name)}"))
      else -> emptyList()
    }

  /** A name as Velero writes it in a label: as it is up to 63 characters, else cut and ended with six characters of its SHA-256. */
  fun labelValue(name: String): String {
    if (name.length <= 63) return name
    val sha = MessageDigest.getInstance("SHA-256").digest(name.toByteArray()).joinToString("") { "%02x".format(it) }
    return name.take(57) + sha.take(6)
  }

  // Backups

  /** A Backup: how it went in words, when, how much it saved, what it holds and where, and the volumes it copied. */
  fun backup(obj: JsonObject, volumes: List<JsonObject> = emptyList(), now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val phase = status.text("phase")
    val started = time(status?.at("startTimestamp"))
    val completed = time(status?.at("completionTimestamp"))
    val expires = time(status?.at("expiration"))
    val errors = status.int("errors") ?: 0
    val warnings = status.int("warnings") ?: 0
    val done = status?.at("progress").int("itemsBackedUp")
    val total = status?.at("progress").int("totalItems")
    val schedule = obj.text("metadata", "labels", SCHEDULE_LABEL)
    val location = spec.text("storageLocation")
    val stats =
      listOfNotNull(
        if (done != null || total != null) stat("${done ?: 0}/${total ?: 0}", R.string.stat_velero_items, total != null && (done ?: 0) < total && phase in ENDED) else null,
        failedCountStat(errors, R.plurals.stat_velero_errors),
        countStat(warnings, R.plurals.stat_velero_warnings),
        started?.let { stat(ObjectFacts.age(Duration.between(it, completed ?: now)), if (completed != null) R.string.stat_took else R.string.stat_running_for) },
      )
    val hooks = status?.at("hookStatus")
    val rows =
      listOfNotNull(
        status.list("validationErrors").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_velero_validation, it.joinToString("\n")) },
        status.text("failureReason")?.let { row(R.string.label_velero_failure, it) },
        startedRow(started, completed, now),
        completed?.let { row(R.string.label_velero_completed, ObjectFacts.moment(it, now)) },
        expires?.let { row(R.string.label_velero_expires, ObjectFacts.moment(it, now)) },
      ) + scope(spec) +
        listOfNotNull(
          spec.text("ttl")?.takeIf { expires == null }?.let { row(R.string.label_velero_ttl, durationSaid(it)) },
          spec.list("volumeSnapshotLocations").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_velero_snapshot_locations, it.joinToString()) },
          spec.text("defaultVolumesToFsBackup")?.let { row(R.string.label_velero_fs_backup, onOff(it)) },
          spec.text("snapshotMoveData")?.takeIf { it == "true" }?.let { row(R.string.label_velero_move_data, onOff(it)) },
          attempted(status, "volumeSnapshotsAttempted", "volumeSnapshotsCompleted")?.let { row(R.string.label_velero_volume_snapshots, it) },
          attempted(status, "csiVolumeSnapshotsAttempted", "csiVolumeSnapshotsCompleted")?.let { row(R.string.label_velero_csi_snapshots, it) },
          attempted(status, "backupItemOperationsAttempted", "backupItemOperationsCompleted", "backupItemOperationsFailed")?.let { row(R.string.label_velero_operations, it) },
          hooks.int("hooksAttempted")?.takeIf { it > 0 }?.let { n -> row(R.string.label_velero_hooks, txt(R.string.velero_hooks, n, hooks.int("hooksFailed") ?: 0)) },
          status.int("queuePosition")?.takeIf { it > 0 }?.let { row(R.string.label_velero_queue, "$it") },
        )
    val failed = phase == "Failed" || phase == "FailedValidation"
    return KindPage(
      stats,
      rows,
      txt(R.string.list_velero_volumes).takeIf { volumes.isNotEmpty() },
      volumes.sortedWith(compareBy({ volumeRank(it) }, { it.text("metadata", "name") })).map(::volumeEntry),
      headline = backupPhase(phase),
      problem =
        when {
          failed -> status.text("failureReason")?.let(::raw) ?: status.list("validationErrors").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.joinToString("\n")?.let(::raw) ?: txt(R.string.velero_backup_failed)
          phase?.contains("PartiallyFailed") == true -> plural(R.plurals.velero_backup_partial, errors, errors)
          else -> null
        },
      links =
        listOfNotNull(
          schedule?.let { txt(R.string.link_velero_schedule) to Ref("Schedule", ns, it, GROUP) },
          location?.let { txt(R.string.link_velero_location) to Ref("BackupStorageLocation", ns, it, GROUP) },
        ) + spec.list("volumeSnapshotLocations").mapNotNull { it.text() }.map { txt(R.string.link_velero_snapshot_location) to Ref("VolumeSnapshotLocation", ns, it, GROUP) },
      health = PageHealth.WARN.takeIf { phase?.contains("PartiallyFailed") == true },
    )
  }

  /** What a backup or a schedule's template takes: namespaces, resources and labels, each only when it narrows anything. */
  private fun scope(spec: JsonElement?): List<Pair<Txt, Txt>> {
    fun names(key: String) = spec.list(key).mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.joinToString()
    return listOfNotNull(
      row(R.string.label_velero_namespaces, names("includedNamespaces")?.takeIf { it != "*" }?.let(::raw) ?: txt(R.string.velero_all)),
      names("excludedNamespaces")?.let { row(R.string.label_velero_excluded_namespaces, it) },
      (names("includedResources") ?: names("includedNamespaceScopedResources"))?.takeIf { it != "*" }?.let { row(R.string.label_velero_resources, it) },
      names("includedClusterScopedResources")?.let { row(R.string.label_velero_cluster_resources, it) },
      (listOfNotNull(names("excludedResources"), names("excludedNamespaceScopedResources"), names("excludedClusterScopedResources")).joinToString().ifEmpty { null })?.let { row(R.string.label_velero_excluded_resources, it) },
      spec.text("includeClusterResources")?.let { row(R.string.label_velero_cluster_included, onOff(it)) },
      LabelSelectors.text(spec?.at("labelSelector"))?.let { row(R.string.label_velero_selector, it) },
      spec.list("orLabelSelectors").mapNotNull { LabelSelectors.text(it) }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_velero_or_selectors, it.joinToString("\n")) },
    )
  }

  /** "2 of 3", "2 of 3 · 1 failed": what was attempted and how much of it completed; null when nothing was. */
  private fun attempted(status: JsonElement?, attempted: String, completed: String, failed: String? = null): Txt? {
    val tried = status.int(attempted)?.takeIf { it > 0 } ?: return null
    val ok = status.int(completed) ?: 0
    return listOfNotNull(txt(R.string.velero_of, ok, tried), failed?.let { status.int(it) }?.takeIf { it > 0 }?.let { txt(R.string.velero_failed_count, it) }).joined(" · ")
  }

  /** The phase of a backup in words. */
  fun backupPhase(phase: String?): Txt =
    txt(
      when (phase) {
        null, "", "New" -> R.string.velero_phase_new
        "Queued" -> R.string.velero_phase_queued
        "ReadyToStart" -> R.string.velero_phase_ready_to_start
        "FailedValidation" -> R.string.velero_phase_failed_validation
        "InProgress" -> R.string.velero_phase_backing_up
        "WaitingForPluginOperations" -> R.string.velero_phase_waiting_plugins
        "WaitingForPluginOperationsPartiallyFailed" -> R.string.velero_phase_waiting_plugins_partial
        "Finalizing" -> R.string.velero_phase_finalizing
        "FinalizingPartiallyFailed" -> R.string.velero_phase_finalizing_partial
        "Completed" -> R.string.velero_phase_completed
        "PartiallyFailed" -> R.string.velero_phase_partially_failed
        "Failed" -> R.string.velero_phase_failed
        "Deleting" -> R.string.velero_phase_deleting
        else -> return raw(phase)
      }
    )

  // Restores

  /** A Restore: from which backup, how it went in words, how much it put back, where, and the volumes it copied. */
  fun restore(obj: JsonObject, volumes: List<JsonObject> = emptyList(), now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val phase = status.text("phase")
    val started = time(status?.at("startTimestamp"))
    val completed = time(status?.at("completionTimestamp"))
    val errors = status.int("errors") ?: 0
    val warnings = status.int("warnings") ?: 0
    val done = status?.at("progress").int("itemsRestored")
    val total = status?.at("progress").int("totalItems")
    val backup = spec.text("backupName")?.ifEmpty { null }
    val schedule = spec.text("scheduleName")?.ifEmpty { null }
    val mapping = (spec?.at("namespaceMapping") as? JsonObject).orEmpty().map { (from, to) -> "$from → ${to.text().orEmpty()}" }
    fun names(key: String) = spec.list(key).mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.joinToString()
    val stats =
      listOfNotNull(
        if (done != null || total != null) stat("${done ?: 0}/${total ?: 0}", R.string.stat_velero_items, total != null && (done ?: 0) < total && phase in ENDED) else null,
        failedCountStat(errors, R.plurals.stat_velero_errors),
        countStat(warnings, R.plurals.stat_velero_warnings),
        started?.let { stat(ObjectFacts.age(Duration.between(it, completed ?: now)), if (completed != null) R.string.stat_took else R.string.stat_running_for, completed == null && Duration.between(it, now) > RESTORE_STUCK) },
      )
    val rows =
      listOfNotNull(
        status.list("validationErrors").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_velero_validation, it.joinToString("\n")) },
        status.text("failureReason")?.let { row(R.string.label_velero_failure, it) },
        if (warnings > 0 && spec.text("existingResourcePolicy") != "update") row(R.string.events_warnings, txt(R.string.velero_restore_kept)) else null,
        backup?.let { row(R.string.label_velero_backup, it) },
        schedule?.let { row(R.string.label_velero_from_schedule, it) },
        startedRow(started, completed, now),
        completed?.let { row(R.string.label_velero_completed, ObjectFacts.moment(it, now)) },
        row(R.string.label_velero_namespaces, names("includedNamespaces")?.takeIf { it != "*" }?.let(::raw) ?: txt(R.string.velero_all)),
        names("excludedNamespaces")?.let { row(R.string.label_velero_excluded_namespaces, it) },
        mapping.takeIf { it.isNotEmpty() }?.let { row(R.string.label_velero_mapping, it.joinToString("\n")) },
        names("includedResources")?.takeIf { it != "*" }?.let { row(R.string.label_velero_resources, it) },
        LabelSelectors.text(spec?.at("labelSelector"))?.let { row(R.string.label_velero_selector, it) },
        spec.text("existingResourcePolicy")?.let { row(R.string.label_velero_existing, it) },
        spec.text("restorePVs")?.let { row(R.string.label_velero_restore_volumes, onOff(it)) },
        attempted(status, "restoreItemOperationsAttempted", "restoreItemOperationsCompleted", "restoreItemOperationsFailed")?.let { row(R.string.label_velero_operations, it) },
      )
    val failed = phase == "Failed" || phase == "FailedValidation"
    return KindPage(
      stats,
      rows,
      txt(R.string.list_velero_volumes).takeIf { volumes.isNotEmpty() },
      volumes.sortedWith(compareBy({ volumeRank(it) }, { it.text("metadata", "name") })).map(::volumeEntry),
      headline = restorePhase(phase),
      problem =
        when {
          failed -> restoreFailure(status)
          phase?.contains("PartiallyFailed") == true -> plural(R.plurals.velero_restore_partial, errors, errors)
          else -> restoreTrouble(obj, now)?.message
        },
      links =
        listOfNotNull(
          backup?.let { txt(R.string.link_velero_backup) to Ref("Backup", ns, it, GROUP) },
          schedule?.let { txt(R.string.link_velero_schedule) to Ref("Schedule", ns, it, GROUP) },
        ) + if (phase in ENDED && !failed) restoredInto(spec).map { raw("namespace") to Ref("Namespace", null, it) } else emptyList(),
      health = PageHealth.WARN.takeIf { phase?.contains("PartiallyFailed") == true },
    )
  }

  /** The first namespaces the restore of [spec] put things in, by the names it gave them there; when it took every one of the backup, those it gave a new name. */
  private fun restoredInto(spec: JsonElement?): List<String> {
    val renamed = (spec?.at("namespaceMapping") as? JsonObject).orEmpty().mapValues { (_, to) -> to.text() }
    val named = spec.list("includedNamespaces").mapNotNull { it.text() }.filter { it != "*" }
    return (if (named.isEmpty()) renamed.values.filterNotNull() else named.map { renamed[it] ?: it }).distinct().take(NAMESPACES)
  }

  private fun restoreFailure(status: JsonElement?): Txt =
    status.text("failureReason")?.let(::raw) ?: status.list("validationErrors").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.joinToString("\n")?.let(::raw) ?: txt(R.string.velero_restore_failed)

  /** How far the Restore [obj] is. */
  fun restoreWay(obj: JsonObject): Txt {
    val phase = restorePhase(obj.text("status", "phase"))
    val total = obj.at("status", "progress").int("totalItems") ?: return phase
    return txt(R.string.velero_restore_way, phase, obj.at("status", "progress").int("itemsRestored") ?: 0, total)
  }

  /** How the Restore [obj] ended; null while it runs. One with warnings may have put back nothing: Velero keeps what exists. */
  fun restoreEnd(obj: JsonObject): WriteEnd? {
    val status = obj.at("status")
    val warnings = status.int("warnings") ?: 0
    val errors = status.int("errors") ?: 0
    return when (status.text("phase")) {
      "Completed" -> if (warnings > 0) WriteEnd(plural(R.plurals.velero_restored_kept, warnings, warnings), waits = true) else WriteEnd(txt(R.string.velero_restored))
      "PartiallyFailed" -> WriteEnd(plural(R.plurals.velero_restored_partly, errors, errors), trouble = true)
      "Failed",
      "FailedValidation" -> WriteEnd(restoreFailure(status), trouble = true)
      else -> null
    }
  }

  /** The phase of a restore in words. */
  fun restorePhase(phase: String?): Txt =
    txt(
      when (phase) {
        null, "", "New" -> R.string.velero_phase_new
        "FailedValidation" -> R.string.velero_phase_failed_validation
        "InProgress" -> R.string.velero_phase_restoring
        "WaitingForPluginOperations" -> R.string.velero_phase_waiting_plugins
        "WaitingForPluginOperationsPartiallyFailed" -> R.string.velero_phase_waiting_plugins_partial
        "Finalizing" -> R.string.velero_phase_finalizing
        "FinalizingPartiallyFailed" -> R.string.velero_phase_finalizing_partial
        "Completed" -> R.string.velero_phase_completed
        "PartiallyFailed" -> R.string.velero_phase_partially_failed
        "Failed" -> R.string.velero_phase_failed
        else -> return raw(phase)
      }
    )

  // Schedules

  /** When a schedule runs next, by Velero's rule: the first time of its cron after its last backup, or after its creation when it made none. Null for a paused or invalid one. */
  fun nextRun(obj: JsonObject): Instant? {
    if (obj.text("spec", "paused") == "true") return null
    val cron = VeleroCron.parse(obj.text("spec", "schedule").orEmpty()) ?: return null
    val last = listOfNotNull(time(obj.at("status", "lastBackup")) ?: time(obj.at("metadata", "creationTimestamp")), time(obj.at("status", "lastSkipped"))).maxOrNull() ?: return null
    return cron.next(last)
  }

  /**
   * The next backup of each Schedule of a list answer (its `items`) within [within] of [now], the
   * soonest first, for "Coming up". A run that is due already, which Velero starts within the
   * minute, is not told.
   */
  fun runsAhead(schedules: List<JsonObject>, now: Instant, within: Duration = QuietNow.RUN_AHEAD): List<ComingUp.Run> =
    schedules
      .mapNotNull { s ->
        val at = nextRun(s)?.takeIf { it.isAfter(now) && !it.isAfter(now.plus(within)) } ?: return@mapNotNull null
        ComingUp.Run("Schedule", s.namespace().orEmpty(), s.text("metadata", "name").orEmpty(), at, GROUP)
      }
      .sortedWith(compareBy({ it.at }, { it.namespace }, { it.name }))

  /** A Schedule: its cron in words, when it runs next, its last backup and how it went, what its backups take, and the backups it made, the worst first, without their count when they could not be [read] (null). */
  fun schedule(obj: JsonObject, read: List<JsonObject>? = emptyList(), now: Instant = Instant.now()): KindPage {
    val backups = read.orEmpty()
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val template = spec?.at("template")
    val status = obj.at("status")
    val text = spec.text("schedule").orEmpty()
    val cron = VeleroCron.parse(text)
    val paused = spec.text("paused") == "true"
    val invalid = status.text("phase") == "FailedValidation" || cron == null
    val next = nextRun(obj)
    val newest = backups.maxByOrNull { started(it) ?: Instant.MIN }
    // The newest backup it made, by hand too, else when Velero last ran it.
    val lastAt = newest?.let(::started) ?: time(status?.at("lastBackup"))
    // Its backups that went wrong in the last day are told here as Now tells them.
    val failed = failedBackups(backups, now).firstOrNull()
    val trouble =
      scheduleTrouble(obj, backups, now)
        ?: failed?.let { f ->
          val count = f.failed + f.partial
          VeleroTrouble.Found(plural(R.plurals.velero_backups_failed, count, count, ObjectFacts.ago(f.at, now)), f.failed > 0, if (f.failed > 0) VeleroTrouble.BACKUP_FAILED else VeleroTrouble.BACKUP_PARTIAL)
        }
    val location = template.text("storageLocation")
    val stats =
      listOfNotNull(
        when {
          paused -> stat(txt(R.string.velero_paused), R.string.stat_velero_next_run)
          next != null -> stat(if (next.isAfter(now)) raw(ObjectFacts.age(Duration.between(now, next))) else txt(R.string.time_now), R.string.stat_velero_next_run)
          else -> null
        },
        stat(lastAt?.let { ObjectFacts.ago(it, now) } ?: txt(R.string.word_never), R.string.stat_velero_last_backup, trouble != null && !invalid),
        read?.let { countStat(it.size, R.plurals.stat_velero_backups) },
        template.text("ttl")?.let { ttl -> stat(durationSaid(ttl), R.string.stat_velero_ttl) },
      )
    val rows =
      listOfNotNull(
        status.list("validationErrors").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_velero_validation, it.joinToString("\n")) },
        row(R.string.label_velero_cron, listOfNotNull(raw(text), cron?.words()).joined(" · ")),
        next?.let { row(R.string.label_velero_next_run, listOfNotNull(txt(R.string.velero_due).takeIf { _ -> !it.isAfter(now) }, clockOf(it, now)).joined(" · ")) },
        lastAt?.let { at -> row(R.string.label_velero_last_backup, listOfNotNull(clockOf(at, now), newest?.let { backupPhase(it.text("status", "phase")) }).joined(" · ")) },
        time(status?.at("lastSkipped"))?.let { row(R.string.label_velero_last_skipped, ObjectFacts.moment(it, now)) },
      ) + scope(template) +
        listOfNotNull(
          template.text("defaultVolumesToFsBackup")?.let { row(R.string.label_velero_fs_backup, onOff(it)) },
          template.text("snapshotVolumes")?.let { row(R.string.label_velero_snapshot_volumes, onOff(it)) },
          spec.text("useOwnerReferencesInBackup")?.takeIf { it == "true" }?.let { row(R.string.label_velero_owned_backups, onOff(it)) },
        )
    val entries =
      backups
        .sortedWith(compareBy<JsonObject> { BACKUP_FAILED.indexOf(it.text("status", "phase")).let { i -> if (i < 0) BACKUP_FAILED.size else i } }.thenByDescending { started(it) ?: Instant.MIN })
        .map { b ->
          val phase = b.text("status", "phase")
          val at = time(b.at("status", "completionTimestamp")) ?: time(b.at("status", "startTimestamp")) ?: time(b.at("metadata", "creationTimestamp"))
          val errors = b.at("status").int("errors") ?: 0
          Entry(
            b.text("metadata", "name").orEmpty(),
            listOfNotNull(backupPhase(phase), at?.let { ObjectFacts.ago(it, now) }, errors.takeIf { it > 0 }?.let { plural(R.plurals.velero_errors, it, it) }).joined(" · "),
            ok =
              when (phase) {
                "Completed" -> true
                in BACKUP_FAILED -> false
                else -> null
              },
            target = Ref("Backup", b.namespace(), b.text("metadata", "name").orEmpty(), GROUP),
          )
        }
    return KindPage(
      stats,
      rows,
      txt(R.string.list_velero_backups).takeIf { entries.isNotEmpty() },
      entries,
      headline =
        txt(
          when {
            invalid -> R.string.velero_schedule_invalid
            paused -> R.string.velero_schedule_paused
            trouble != null -> R.string.velero_schedule_needs_look
            // Not validated yet: Velero has not taken it.
            status.text("phase").isNullOrEmpty() || status.text("phase") == "New" -> R.string.velero_phase_new
            else -> R.string.velero_schedule_enabled
          }
        ),
      problem = if (invalid) status.list("validationErrors").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.joinToString("\n")?.let(::raw) ?: txt(R.string.velero_schedule_unreadable, text) else trouble?.message,
      links =
        listOfNotNull(
          newest?.let { txt(R.string.link_velero_last_backup) to Ref("Backup", ns, it.text("metadata", "name").orEmpty(), GROUP) },
          location?.let { txt(R.string.link_velero_location) to Ref("BackupStorageLocation", ns, it, GROUP) },
        ),
      health = PageHealth.WARN.takeIf { trouble != null && !trouble.failing },
      stopped = txt(R.string.velero_schedule_paused).takeIf { paused },
    )
  }

  // Storage

  /** A BackupStorageLocation: whether Velero can reach it and why not, where it writes, and whether it is the default. */
  fun location(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val phase = status.text("phase")
    val bucket = spec?.at("objectStorage").text("bucket")
    val prefix = spec?.at("objectStorage").text("prefix")
    val validated = time(status?.at("lastValidationTime"))
    val access = spec.text("accessMode") ?: "ReadWrite"
    val default = spec.text("default") == "true"
    val credential = spec?.at("credential")
    val stats =
      listOfNotNull(
        stat(txt(if (default) R.string.word_yes else R.string.word_no), R.string.stat_velero_default),
        stat(access, R.string.stat_velero_access),
        validated?.let { stat(ObjectFacts.ago(it, now), R.string.stat_velero_validated) },
      )
    val config = (spec?.at("config") as? JsonObject).orEmpty().map { (k, v) -> "$k: ${v.text().orEmpty()}" }
    val rows =
      listOfNotNull(
        spec.text("provider")?.let { row(R.string.label_velero_provider, it) },
        bucket?.let { row(R.string.label_velero_bucket, listOfNotNull(it, prefix).joinToString("/")) },
        config.takeIf { it.isNotEmpty() }?.let { row(R.string.label_velero_config, it.joinToString("\n")) },
        credential?.text("name")?.let { row(R.string.label_velero_credential, listOfNotNull(it, credential.text("key")).joinToString(" · ")) },
        validated?.let { row(R.string.label_velero_last_validation, ObjectFacts.moment(it, now)) },
        time(status?.at("lastSyncedTime"))?.let { row(R.string.label_velero_last_sync, ObjectFacts.moment(it, now)) },
        spec.text("validationFrequency")?.let { row(R.string.label_velero_validation_every, it) },
        spec.text("backupSyncPeriod")?.let { row(R.string.label_velero_sync_every, it) },
        spec?.at("objectStorage").text("caCert")?.let { row(R.string.label_velero_ca, txt(R.string.word_yes)) },
      )
    return KindPage(
      stats,
      rows,
      headline =
        txt(
          when (phase) {
            "Available" -> R.string.velero_available
            "Unavailable" -> R.string.velero_unavailable
            else -> R.string.velero_not_validated
          }
        ),
      problem = locationTrouble(obj, now)?.message,
      links = listOfNotNull(credential?.text("name")?.let { txt(R.string.link_secret) to Ref("Secret", ns, it) }),
    )
  }

  /** A VolumeSnapshotLocation: its provider and settings, and whether Velero found it usable. */
  fun snapshotLocation(obj: JsonObject): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val phase = obj.at("status").text("phase")
    val config = (spec?.at("config") as? JsonObject).orEmpty().map { (k, v) -> "$k: ${v.text().orEmpty()}" }
    val credential = spec?.at("credential")
    val rows =
      listOfNotNull(
        spec.text("provider")?.let { row(R.string.label_velero_provider, it) },
        config.takeIf { it.isNotEmpty() }?.let { row(R.string.label_velero_config, it.joinToString("\n")) },
        credential?.text("name")?.let { row(R.string.label_velero_credential, listOfNotNull(it, credential.text("key")).joinToString(" · ")) },
      )
    return KindPage(
      rows = rows,
      headline = phase?.let { txt(if (it == "Available") R.string.velero_available else R.string.velero_unavailable) } ?: raw(spec.text("provider") ?: "VolumeSnapshotLocation"),
      problem = if (phase == "Unavailable") txt(R.string.velero_snapshot_location_unavailable) else null,
      links = listOfNotNull(credential?.text("name")?.let { txt(R.string.link_secret) to Ref("Secret", ns, it) }),
    )
  }

  /** A BackupRepository: the repository of one namespace's volume data in a storage location, whether it is ready, and its maintenance. */
  fun repository(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val phase = status.text("phase")
    val maintained = time(status?.at("lastMaintenanceTime"))
    val location = spec.text("backupStorageLocation")
    val runs =
      status.list("recentMaintenance").reversed().map { m ->
        val started = time(m.at("startTimestamp"))
        Entry(
          started?.toString() ?: "",
          listOfNotNull(m.text("result")?.let(::raw), started?.let { ObjectFacts.ago(it, now) }, m.text("message")?.let(::raw)).joined(" · "),
          ok = m.text("result")?.let { it == "Succeeded" },
        )
      }
    return KindPage(
      listOfNotNull(
        spec.text("repositoryType")?.let { stat(it, R.string.stat_velero_type) },
        stat(maintained?.let { ObjectFacts.ago(it, now) } ?: txt(R.string.word_never), R.string.stat_velero_maintained),
      ),
      listOfNotNull(
        spec.text("volumeNamespace")?.let { row(R.string.label_velero_volume_namespace, it) },
        location?.let { row(R.string.label_velero_location, it) },
        spec.text("resticIdentifier")?.let { row(R.string.label_velero_repository, it) },
        spec.text("maintenanceFrequency")?.let { row(R.string.label_velero_maintenance_every, it) },
      ),
      txt(R.string.list_velero_maintenance).takeIf { runs.isNotEmpty() },
      runs,
      headline =
        when (phase) {
          "Ready" -> txt(R.string.state_ready)
          "NotReady" -> txt(R.string.state_not_ready)
          null, "", "New" -> txt(R.string.velero_phase_new)
          else -> raw(phase)
        },
      problem = if (phase == "NotReady") status.text("message")?.let(::raw) ?: txt(R.string.state_not_ready) else null,
      links =
        listOfNotNull(
          location?.let { txt(R.string.link_velero_location) to Ref("BackupStorageLocation", ns, it, GROUP) },
          spec.text("volumeNamespace")?.let { txt(R.string.link_ns) to Ref("Namespace", null, it) },
        ),
    )
  }

  // Volumes

  /** A PodVolumeBackup, PodVolumeRestore, DataUpload or DataDownload: how far its copy went, what it copies, and on which node. */
  fun volume(kind: String, obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val phase = status.text("phase")
    val done = status?.at("progress").long("bytesDone")
    val total = status?.at("progress").long("totalBytes")
    val started = time(status?.at("startTimestamp"))
    val completed = time(status?.at("completionTimestamp"))
    val labels = obj.at("metadata", "labels")
    val backup = labels.text(BACKUP_LABEL)?.let { name -> owner(obj, "Backup") ?: name }
    val restore = labels.text(RESTORE_LABEL)?.let { name -> owner(obj, "Restore") ?: name }
    val pod = spec?.at("pod")
    val claim =
      when (kind) {
        "DataUpload" -> spec.text("sourcePVC")?.let { it to spec.text("sourceNamespace") }
        "DataDownload" -> spec?.at("targetVolume").let { t -> t.text("pvc")?.let { it to t.text("namespace") } }
        else -> null
      }
    val node = status.text("node") ?: spec.text("node")
    val stats =
      listOfNotNull(
        total?.takeIf { it > 0 }?.let { stat("${(100 * (done ?: 0) / it).coerceIn(0, 100)} %", R.string.stat_velero_copied) },
        total?.let { stat(KindPages.bytes((done ?: 0).toString()), R.string.stat_velero_bytes) },
        started?.let { stat(ObjectFacts.age(Duration.between(it, completed ?: now)), if (completed != null) R.string.stat_took else R.string.stat_running_for) },
      )
    val rows =
      listOfNotNull(
        pod?.text("name")?.let { row(R.string.label_velero_pod, listOfNotNull(pod.text("namespace"), it).joinToString("/") + spec.text("volume")?.let { v -> " · $v" }.orEmpty()) },
        claim?.let { (name, namespace) -> row(R.string.label_velero_claim, listOfNotNull(namespace, name).joinToString("/")) },
        total?.let { row(R.string.label_velero_progress, "${KindPages.bytes((done ?: 0).toString())} / ${KindPages.bytes(it.toString())}") },
        node?.let { row(R.string.label_velero_node, it) },
        (spec.text("uploaderType") ?: spec.text("datamover") ?: spec.text("snapshotType"))?.let { row(R.string.label_velero_mover, it) },
        (status.text("snapshotID") ?: spec.text("snapshotID"))?.ifEmpty { null }?.let { row(R.string.label_velero_snapshot, it) },
        spec.text("backupStorageLocation")?.let { row(R.string.label_velero_location, it) },
        startedRow(started, completed, now),
        completed?.let { row(R.string.label_velero_completed, ObjectFacts.moment(it, now)) },
      )
    return KindPage(
      stats,
      rows,
      headline = volumePhase(phase),
      problem = if (phase == "Failed" || phase == "Canceled") status.text("message")?.ifEmpty { null }?.let(::raw) ?: volumePhase(phase) else null,
      links =
        listOfNotNull(
          backup?.let { txt(R.string.link_velero_backup) to Ref("Backup", ns, it, GROUP) },
          restore?.let { txt(R.string.link_velero_restore) to Ref("Restore", ns, it, GROUP) },
          pod?.text("name")?.let { txt(R.string.link_pod) to Ref("Pod", pod.text("namespace") ?: ns, it) },
          claim?.let { (name, namespace) -> txt(R.string.link_velero_claim) to Ref("PersistentVolumeClaim", namespace ?: ns, name) },
          node?.let { txt(R.string.link_on) to Ref("Node", null, it) },
        ),
    )
  }

  /** The name of the owner of [kind] of [obj], which its label may only hold cut. */
  private fun owner(obj: JsonObject, kind: String): String? = obj.list("metadata", "ownerReferences").firstOrNull { it.text("kind") == kind }?.text("name")

  private fun volumePhase(phase: String?): Txt =
    txt(
      when (phase) {
        null, "", "New" -> R.string.velero_phase_new
        "Accepted", "Prepared" -> R.string.velero_phase_preparing
        "InProgress" -> R.string.velero_phase_copying
        "Canceling" -> R.string.velero_phase_canceling
        "Canceled" -> R.string.velero_phase_canceled
        "Completed" -> R.string.velero_phase_completed
        "Failed" -> R.string.velero_phase_failed
        else -> return raw(phase)
      }
    )

  /** The failed volumes first, then the ones under way. */
  private fun volumeRank(o: JsonObject): Int =
    when (o.text("status", "phase")) {
      "Failed", "Canceled" -> 0
      "Completed" -> 2
      else -> 1
    }

  /** A volume of a backup or a restore as a line of its page: the pod's volume or the claim, its state and how much it copied. */
  private fun volumeEntry(o: JsonObject): Entry {
    val restored = o.text("metadata", "labels", RESTORE_LABEL) != null
    val kind = o.text("kind") ?: if (o.at("spec", "pod") != null) (if (restored) "PodVolumeRestore" else "PodVolumeBackup") else if (restored) "DataDownload" else "DataUpload"
    val spec = o.at("spec")
    val status = o.at("status")
    val phase = status.text("phase")
    val title =
      spec?.at("pod")?.text("name")?.let { pod -> "$pod · ${spec.text("volume").orEmpty()}" }
        ?: spec.text("sourcePVC")
        ?: spec?.at("targetVolume").text("pvc")
        ?: o.text("metadata", "name").orEmpty()
    val done = status?.at("progress").long("bytesDone")
    val total = status?.at("progress").long("totalBytes")
    return Entry(
      title,
      listOfNotNull(volumePhase(phase), total?.let { raw("${KindPages.bytes((done ?: 0).toString())} / ${KindPages.bytes(it.toString())}") }, status.text("message")?.ifEmpty { null }?.takeIf { phase == "Failed" }?.let(::raw)).joined(" · "),
      ok =
        when (phase) {
          "Completed" -> true
          "Failed", "Canceled" -> false
          else -> null
        },
      target = Ref(kind, o.namespace(), o.text("metadata", "name").orEmpty(), GROUP),
    )
  }

  // What needs a person

  /** Why a BackupStorageLocation needs a person: Velero cannot reach it, and backups to it fail. Not before its first validation, a few minutes after it was made. */
  fun locationTrouble(obj: JsonObject, now: Instant): VeleroTrouble.Found? {
    if (obj.at("status").text("phase") != "Unavailable" || settingUp(obj, now)) return null
    return VeleroTrouble.Found(obj.at("status").text("message")?.ifEmpty { null }?.let(::raw) ?: txt(R.string.velero_unavailable), failing = true, VeleroTrouble.LOCATION)
  }

  /**
   * Why a Schedule needs a person: Velero cannot read it; it made no backup for [LATE_PERIODS]
   * of its periods; or its newest backup went wrong over [FAILED_RECENT] ago, which no failure
   * of the last day tells any more ([backups] are the ones it made). A paused one is stopped on
   * purpose.
   */
  fun scheduleTrouble(obj: JsonObject, backups: List<JsonObject>, now: Instant): VeleroTrouble.Found? {
    if (obj.text("spec", "paused") == "true") return null
    val text = obj.text("spec", "schedule").orEmpty()
    val cron = VeleroCron.parse(text)
    if (obj.at("status").text("phase") == "FailedValidation" || cron == null) {
      return VeleroTrouble.Found(obj.list("status", "validationErrors").mapNotNull { it.text() }.firstOrNull()?.let(::raw) ?: txt(R.string.velero_schedule_unreadable, text), failing = true, VeleroTrouble.SCHEDULE_INVALID)
    }
    val last = time(obj.at("status", "lastBackup"))
    val since = last ?: time(obj.at("metadata", "creationTimestamp")) ?: return null
    val period = cron.period(since)
    if (period != null && Duration.between(since, now) > period.multipliedBy(LATE_PERIODS)) {
      return VeleroTrouble.Found(if (last == null) txt(R.string.velero_schedule_never, ObjectFacts.age(Duration.between(since, now))) else txt(R.string.velero_schedule_late, ObjectFacts.age(Duration.between(last, now)), ObjectFacts.age(period)), failing = false, VeleroTrouble.SCHEDULE_LATE)
    }
    val newest = backups.filter { it.at("status").text("phase") in ENDED }.maxByOrNull { started(it) ?: Instant.MIN } ?: return null
    val phase = newest.at("status").text("phase")
    val at = ended(newest) ?: return null
    if (phase !in BACKUP_FAILED || Duration.between(at, now) <= FAILED_RECENT) return null
    return VeleroTrouble.Found(txt(R.string.velero_schedule_last_failed, backupPhase(phase), ObjectFacts.age(Duration.between(at, now))), failing = false, VeleroTrouble.LAST_FAILED)
  }

  /** Why a Restore needs a person: it failed within [FAILED_RECENT], or it has run for over [RESTORE_STUCK]. */
  fun restoreTrouble(obj: JsonObject, now: Instant): VeleroTrouble.Found? {
    val status = obj.at("status")
    val phase = status.text("phase")
    if (phase in ENDED) {
      val at = ended(obj) ?: return null
      if (phase == "Completed" || Duration.between(at, now) > FAILED_RECENT) return null
      return VeleroTrouble.Found(status.text("failureReason")?.let(::raw) ?: restorePhase(phase), failing = phase != "PartiallyFailed", VeleroTrouble.RESTORE_FAILED)
    }
    val started = time(status?.at("startTimestamp")) ?: time(obj.at("metadata", "creationTimestamp")) ?: return null
    if (Duration.between(started, now) <= RESTORE_STUCK) return null
    return VeleroTrouble.Found(txt(R.string.velero_restore_stuck, restorePhase(phase), ObjectFacts.age(Duration.between(started, now))), failing = false, VeleroTrouble.RESTORE_STUCK)
  }

  /**
   * The backups that went wrong within [FAILED_RECENT], by the schedule that made them (null
   * for one made by hand, one group each): a group a later backup of the schedule completed
   * since has healed and is left out. Each is the schedule or the backup, its namespace, the
   * failed and partly failed count, the newest of them and when it ended.
   */
  fun failedBackups(backups: List<JsonObject>, now: Instant): List<FailedBackups> =
    backups
      .groupBy { b -> b.namespace().orEmpty() to (b.text("metadata", "labels", SCHEDULE_LABEL) ?: "\u0000" + b.text("metadata", "name").orEmpty()) }
      .mapNotNull { (key, group) ->
        val recent = group.filter { b -> b.at("status").text("phase") in BACKUP_FAILED && ended(b)?.let { Duration.between(it, now) <= FAILED_RECENT } == true }
        val newest = recent.maxByOrNull { ended(it)!! } ?: return@mapNotNull null
        val healed = group.any { b -> b.at("status").text("phase") == "Completed" && ended(b)?.isAfter(ended(newest)) == true }
        if (healed) return@mapNotNull null
        val schedule = key.second.takeIf { !it.startsWith("\u0000") }
        val partial = recent.count { it.at("status").text("phase") == "PartiallyFailed" }
        FailedBackups(key.first, schedule, newest.text("metadata", "name").orEmpty(), recent.size - partial, partial, ended(newest)!!, newest.at("status").text("phase").orEmpty(), newest.at("status").text("failureReason") ?: newest.list("status", "validationErrors").firstOrNull()?.text())
      }

  /** Backups of one schedule, or one backup made by hand, that went wrong lately: see [failedBackups]. */
  data class FailedBackups(val namespace: String, val schedule: String?, val newest: String, val failed: Int, val partial: Int, val at: Instant, val phase: String, val reason: String?)

  /** When a backup or a restore ended, or was last known to be going. */
  /**
   * When a backup started, else when its object was made: a backup Velero synced from its
   * storage location into a cluster carries the time of the sync as its creation.
   */
  private fun started(o: JsonObject): Instant? = time(o.at("status", "startTimestamp")) ?: time(o.at("metadata", "creationTimestamp"))

  private fun ended(o: JsonObject): Instant? = time(o.at("status", "completionTimestamp")) ?: time(o.at("status", "startTimestamp")) ?: time(o.at("metadata", "creationTimestamp"))

  // Reading JSON

  private fun onOff(value: String): Txt = txt(if (value == "true") R.string.word_on else R.string.word_off)

  private fun settingUp(obj: JsonObject, now: Instant): Boolean = time(obj.at("metadata", "creationTimestamp"))?.let { Duration.between(it, now) < SETUP_GRACE } ?: false

  private fun time(e: JsonElement?): Instant? = (e as? JsonPrimitive)?.contentOrNull?.let { runCatching { Instant.parse(it) }.getOrNull() }

  private fun JsonObject.namespace(): String? = text("metadata", "namespace")

  private fun JsonElement?.int(key: String): Int? = this.text(key)?.toIntOrNull()

  private fun JsonElement?.long(key: String): Long? = this.text(key)?.toLongOrNull()
}

/** What of Velero needs a person, as Now groups its items: the trouble of its items. */
object VeleroTrouble {
  const val BACKUP_FAILED = "velero-backup-failed"
  const val BACKUP_PARTIAL = "velero-backup-partial"
  const val LOCATION = "velero-location"
  const val SCHEDULE_INVALID = "velero-schedule-invalid"
  const val SCHEDULE_LATE = "velero-schedule-late"
  const val LAST_FAILED = "velero-last-failed"
  const val RESTORE_FAILED = "velero-restore-failed"
  const val RESTORE_STUCK = "velero-restore-stuck"

  /** What is wrong in words, whether it already fails, and which [trouble] it is. */
  data class Found(val message: Txt, val failing: Boolean, val trouble: String)
}
