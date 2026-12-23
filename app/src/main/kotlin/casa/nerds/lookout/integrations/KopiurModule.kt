package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.gone404
import casa.nerds.lookout.integrations.IntegrationReads.items
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.KopiurPages
import casa.nerds.lookout.kube.KopiurTrouble
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What Now reads of Kopiur, as JSON: its Repositories and ClusterRepositories in one. */
data class KopiurLists(val schedules: List<JsonObject>, val snapshots: List<JsonObject>, val repositories: List<JsonObject>, val restores: List<JsonObject>, val maintenances: List<JsonObject>)

/**
 * What of Kopiur needs a person: a schedule whose snapshots failed in the last day, that Kopiur
 * stalled or that is late, a snapshot that waits on something it names, a repository it cannot
 * use, a restore that failed or does not end, a maintenance that keeps failing.
 */
object KopiurModule : IntegrationModule<KopiurLists> {
  /** The namespaced kinds read, with their plurals, in the order of [KopiurLists]. */
  private val KINDS = listOf("SnapshotSchedule" to "snapshotschedules", "Snapshot" to "snapshots", "Repository" to "repositories", "Restore" to "restores", "Maintenance" to "maintenances")

  private val SHARED = Listed(KopiurPages.GROUP, "clusterrepositories", namespaced = false)

  override val kind = IntegrationKind.KOPIUR

  override val lists = KINDS.map { Listed(KopiurPages.GROUP, it.second) }.toSet() + SHARED

  override val watched = mapOf(KopiurPages.GROUP to KINDS.map { it.first }.toSet() + "ClusterRepository")

  override fun named(kind: String): Txt = raw("Kopiur $kind")

  /**
   * Each kind is read on its own. A ClusterRepository is read whole or not at all: credentials
   * that may not list them skip them, and the access keeps the refusal.
   */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): KopiurLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val (schedules, snapshots, repositories, restores, maintenances) = KINDS.map { (kind, plural) -> async { kept(kinds, kube, versionOf, KopiurPages.GROUP, kind, plural) } }
    val shared =
      async {
        runCatching { gone404 { versionOf(KopiurPages.GROUP, "ClusterRepository")?.let { v -> kube.access.list(SHARED) { items(kube.raw("/apis/${KopiurPages.GROUP}/$v/clusterrepositories")) } }.orEmpty() } }.getOrDefault(emptyList())
      }
    KopiurLists(schedules.await(), snapshots.await(), repositories.await() + shared.await(), restores.await(), maintenances.await()).also { kinds.check() }
  }

  /**
   * Failing first. The snapshots that failed in the last day are one item per schedule, which
   * lists them, or per policy for the ones made by hand ([KopiurPages.failedSnapshots]); a
   * snapshot that waits is left out when its repository is told already.
   */
  override fun problems(read: KopiurLists, now: Instant): List<AttentionItem.OfModule> {
    fun meta(o: JsonObject, key: String) = ((o["metadata"] as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    fun found(items: List<JsonObject>, kind: (JsonObject) -> String, find: (JsonObject) -> KopiurTrouble.Found?) =
      items.mapNotNull { o -> find(o)?.let { f -> item(kind(o), meta(o, "namespace"), meta(o, "name"), f.message, f.failing, f.trouble) } }
    val failed =
      KopiurPages.failedSnapshots(read.snapshots, now).map { f ->
        val message = KopiurPages.failedLine(f, now)
        item(if (f.schedule != null) "SnapshotSchedule" else "Snapshot", f.namespace, f.schedule ?: f.newest, f.reason?.let { message + ": $it" } ?: message, failing = true, trouble = KopiurTrouble.SNAPSHOT_FAILED)
      }
    val unusable = found(read.repositories, { o -> if (meta(o, "namespace").isEmpty()) "ClusterRepository" else "Repository" }) { KopiurPages.repositoryTrouble(it, now) }
    val told = unusable.map { it.name }.toSet()
    val waiting =
      found(read.snapshots, { "Snapshot" }) { s ->
        val repository = ((((s["status"] as? JsonObject)?.get("resolved") as? JsonObject)?.get("repository") as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull
        if (repository != null && repository in told) null else KopiurPages.waiting(s, now)
      }
    val late = found(read.schedules, { "SnapshotSchedule" }) { KopiurPages.scheduleTrouble(it, now) }
    val restoring = found(read.restores, { "Restore" }) { KopiurPages.restoreTrouble(it, now) }
    val maintaining = found(read.maintenances, { "Maintenance" }) { KopiurPages.maintenanceTrouble(it) }
    return (unusable + failed + late + waiting + restoring + maintaining).sortedWith(compareBy({ it.severity }, { it.namespace }, { it.name }))
  }

  private fun item(kind: String, namespace: String, name: String, message: Txt, failing: Boolean, trouble: String) = AttentionItem.OfModule(this.kind, kind, KopiurPages.GROUP, namespace, name, message, failing, trouble)

  override fun timing(trouble: String): Boolean = trouble == KopiurTrouble.SCHEDULE_LATE || trouble == KopiurTrouble.SCHEDULE_BLOCKED

  /** Kopiur writes each next run on its schedule. */
  override fun runsAhead(read: KopiurLists, now: Instant): List<ComingUp.Run> = KopiurPages.runsAhead(read.schedules, now)

  /** A Snapshot's finalizer deletes the kopia snapshot with it, unless its deletionPolicy keeps it. */
  override fun deletes(kind: String, group: String?): ModuleDelete? =
    if (kind == "Snapshot" && group == KopiurPages.GROUP) ModuleDelete(effect = R.string.delete_effect_kopiur_snapshot) else null

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == KopiurPages.GROUP) KopiurWrites.actions(kind, obj, path) else emptyList()

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      KopiurTrouble.SNAPSHOT_FAILED -> R.string.now_group_kopiur_snapshot_failed
      KopiurTrouble.SNAPSHOT_WAITING -> R.string.now_group_kopiur_snapshot_waiting
      KopiurTrouble.REPOSITORY -> R.string.now_group_kopiur_repository
      KopiurTrouble.SCHEDULE_BLOCKED -> R.string.now_group_kopiur_schedule_blocked
      KopiurTrouble.SCHEDULE_LATE -> R.string.now_group_kopiur_schedule_late
      KopiurTrouble.RESTORE_STUCK -> R.string.now_group_kopiur_restore_stuck
      KopiurTrouble.MAINTENANCE -> R.string.now_group_kopiur_maintenance
      else -> R.string.now_group_kopiur_restore_failed
    }
}
