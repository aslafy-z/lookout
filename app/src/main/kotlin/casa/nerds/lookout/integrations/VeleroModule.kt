package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What Now reads of Velero, as JSON. */
data class VeleroLists(val schedules: List<JsonObject>, val backups: List<JsonObject>, val locations: List<JsonObject>, val restores: List<JsonObject>)

/**
 * What of Velero needs a person: a schedule whose backups failed in the last day or that is
 * late, a backup made by hand that failed, a storage location Velero cannot reach, a restore
 * that failed or does not end.
 */
object VeleroModule : IntegrationModule<VeleroLists> {
  /** The kinds read, with their plurals, in the order of [VeleroLists]. */
  private val KINDS = listOf("Schedule" to "schedules", "Backup" to "backups", "BackupStorageLocation" to "backupstoragelocations", "Restore" to "restores")

  override val kind = IntegrationKind.VELERO

  override val known =
    Known.each(
      VeleroPages.GROUP, listOf("v1"), "Backup", "Restore", "Schedule", "BackupStorageLocation", "VolumeSnapshotLocation", "PodVolumeBackup", "PodVolumeRestore",
      "DeleteBackupRequest", "DownloadRequest", "ServerStatusRequest", "BackupRepository",
    ) + Known.each(VeleroPages.GROUP, listOf("v2alpha1"), "DataUpload", "DataDownload")

  override val searched =
    listOf(
      ResourceType("Backup", VeleroPages.GROUP, "v1", "backups", namespaced = true),
      ResourceType("Restore", VeleroPages.GROUP, "v1", "restores", namespaced = true),
      ResourceType("Schedule", VeleroPages.GROUP, "v1", "schedules", namespaced = true),
      ResourceType("BackupStorageLocation", VeleroPages.GROUP, "v1", "backupstoragelocations", namespaced = true),
    )

  override val words =
    mapOf(
      "backup" to "Backup", "backups" to "Backup", "restore" to "Restore", "restores" to "Restore",
      "schedule" to "Schedule", "schedules" to "Schedule", "bsl" to "BackupStorageLocation", "backupstoragelocation" to "BackupStorageLocation",
    )

  override val lists = KINDS.map { Listed(VeleroPages.GROUP, it.second) }.toSet()

  override val watched = mapOf(VeleroPages.GROUP to KINDS.map { it.first }.toSet())

  override fun named(kind: String): Txt = raw("Velero $kind")

  /** Each kind is read on its own. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): VeleroLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val (schedules, backups, locations, restores) = KINDS.map { (kind, plural) -> async { kept(kinds, kube, versionOf, VeleroPages.GROUP, kind, plural) } }
    VeleroLists(schedules.await(), backups.await(), locations.await(), restores.await()).also { kinds.check() }
  }

  /**
   * Failing first. The backups that failed in the last day are one item per schedule
   * ([VeleroPages.failedBackups]), which lists them; a schedule told for them is not told again
   * for its last backup.
   */
  override fun problems(read: VeleroLists, now: Instant): List<AttentionItem.OfModule> {
    fun meta(o: JsonObject, key: String) = ((o["metadata"] as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    val failed =
      VeleroPages.failedBackups(read.backups, now).map { f ->
        val count = f.failed + f.partial
        val message = if (f.schedule != null) plural(R.plurals.velero_backups_failed, count, count, ObjectFacts.ago(f.at, now)) else VeleroPages.backupPhase(f.phase)
        item(
          if (f.schedule != null) "Schedule" else "Backup",
          f.namespace,
          f.schedule ?: f.newest,
          f.reason?.let { message + ": $it" } ?: message,
          failing = f.failed > 0,
          trouble = if (f.failed > 0) VeleroTrouble.BACKUP_FAILED else VeleroTrouble.BACKUP_PARTIAL,
        )
      }
    val told = failed.filter { it.kind == "Schedule" }.map { it.namespace to it.name }.toSet()
    val bySchedule = read.backups.groupBy { b -> meta(b, "namespace") to ((b["metadata"] as? JsonObject)?.get("labels") as? JsonObject)?.get(VeleroPages.SCHEDULE_LABEL)?.let { (it as? JsonPrimitive)?.contentOrNull } }
    fun found(kind: String, items: List<JsonObject>, find: (JsonObject) -> VeleroTrouble.Found?) =
      items.mapNotNull { o -> find(o)?.let { f -> item(kind, meta(o, "namespace"), meta(o, "name"), f.message, f.failing, f.trouble) } }
    val late =
      found("Schedule", read.schedules) { s -> VeleroPages.scheduleTrouble(s, bySchedule[meta(s, "namespace") to meta(s, "name")].orEmpty(), now) }
        .filter { it.trouble != VeleroTrouble.LAST_FAILED || (it.namespace to it.name) !in told }
    val unreachable = found("BackupStorageLocation", read.locations) { VeleroPages.locationTrouble(it, now) }
    val restoring = found("Restore", read.restores) { VeleroPages.restoreTrouble(it, now) }
    return (unreachable + failed + late + restoring).sortedWith(compareBy({ it.severity }, { it.namespace }, { it.name }))
  }

  private fun item(kind: String, namespace: String, name: String, message: Txt, failing: Boolean, trouble: String) = AttentionItem.OfModule(this.kind, kind, VeleroPages.GROUP, namespace, name, message, failing, trouble)

  override fun timing(trouble: String): Boolean = trouble == VeleroTrouble.SCHEDULE_LATE || trouble == VeleroTrouble.SCHEDULE_INVALID

  override fun runsAhead(read: VeleroLists, now: Instant): List<ComingUp.Run> = VeleroPages.runsAhead(read.schedules, now)

  override fun covers(of: Covered, read: VeleroLists?, now: Instant): List<Cover> = read?.backups.orEmpty().mapNotNull { VeleroScope.cover(it, of, now) }

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == VeleroPages.GROUP) VeleroWrites.actions(kind, obj, path) else emptyList()

  // A backup goes through a DeleteBackupRequest, among its actions: a delete of the object alone leaves its files.
  override fun deletable(kind: String, group: String?): Boolean = kind != "Backup" || group != VeleroPages.GROUP

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = if (group == VeleroPages.GROUP) VeleroPages.of(kind, obj, now) else null

  /**
   * With what it lists beside the object ([VeleroPages.related]): the volumes of a backup or a
   * restore, the backups of a schedule. A list that cannot be read leaves its part empty: the
   * object's own status still tells.
   */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    if (of.group != VeleroPages.GROUP) return@coroutineScope null
    val lists = of.namespace?.let { ns -> VeleroPages.related(of.kind, of.name).map { (kind, plural, selector) -> async { IntegrationReads.within(kube, versionOf, VeleroPages.GROUP, kind, plural, ns, selector) } } }.orEmpty()
    val obj = of.json()
    val beside = lists.awaitAll()
    VeleroPages.of(of.kind, obj, Instant.now(), if (of.kind == "Schedule") VeleroPages.Related(backups = beside.singleOrNull()) else VeleroPages.Related(volumes = beside.flatMap { it.orEmpty() }))
  }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      VeleroTrouble.BACKUP_FAILED -> R.string.now_group_velero_backup_failed
      VeleroTrouble.BACKUP_PARTIAL -> R.string.now_group_velero_backup_partial
      VeleroTrouble.LOCATION -> R.string.now_group_velero_location
      VeleroTrouble.SCHEDULE_INVALID -> R.string.now_group_velero_schedule_invalid
      VeleroTrouble.SCHEDULE_LATE -> R.string.now_group_velero_schedule_late
      VeleroTrouble.LAST_FAILED -> R.string.now_group_velero_last_failed
      VeleroTrouble.RESTORE_STUCK -> R.string.now_group_velero_restore_stuck
      else -> R.string.now_group_velero_restore_failed
    }
}
