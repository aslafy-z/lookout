package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.gone404
import casa.nerds.lookout.integrations.IntegrationReads.items
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.ApiPath
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What Now reads of Kopiur, as JSON: its Repositories and ClusterRepositories in one. */
data class KopiurLists(
  val schedules: List<JsonObject>,
  val snapshots: List<JsonObject>,
  val repositories: List<JsonObject>,
  val restores: List<JsonObject>,
  val maintenances: List<JsonObject>,
  /** The SnapshotPolicies the schedules name that do not exist. */
  val gone: Set<Ref> = emptySet(),
)

/**
 * What of Kopiur needs a person: a schedule whose snapshots failed in the last day, that Kopiur
 * stalled, whose policy does not exist or that is late, a snapshot that waits on something it
 * names, a repository it cannot use, a restore that failed or does not end, a maintenance that
 * keeps failing.
 */
object KopiurModule : IntegrationModule<KopiurLists> {
  /** The namespaced kinds read, with their plurals, in the order of [KopiurLists]. */
  private val KINDS = listOf("SnapshotSchedule" to "snapshotschedules", "Snapshot" to "snapshots", "Repository" to "repositories", "Restore" to "restores", "Maintenance" to "maintenances")

  /** The deletion policies of a Snapshot that leave the kopia snapshot in its repository. */
  private val KEEPING = setOf("Retain", "Orphan")

  private val SHARED = Listed(KopiurPages.GROUP, "clusterrepositories", namespaced = false)

  private const val POLICIES = "snapshotpolicies"

  override val kind = IntegrationKind.KOPIUR

  /** All nine of its CRDs. */
  override val known =
    Known.each(
      KopiurPages.GROUP, listOf("v1alpha1"), "Repository", "ClusterRepository", "SnapshotPolicy", "Snapshot", "SnapshotSchedule", "Restore", "Maintenance",
      "RepositoryReplication", "SnapshotReplication",
    )

  override val searched =
    listOf(
      ResourceType("Snapshot", KopiurPages.GROUP, "v1alpha1", "snapshots", namespaced = true),
      ResourceType("SnapshotPolicy", KopiurPages.GROUP, "v1alpha1", "snapshotpolicies", namespaced = true),
      ResourceType("SnapshotSchedule", KopiurPages.GROUP, "v1alpha1", "snapshotschedules", namespaced = true),
      ResourceType("Restore", KopiurPages.GROUP, "v1alpha1", "restores", namespaced = true),
      ResourceType("Repository", KopiurPages.GROUP, "v1alpha1", "repositories", namespaced = true),
      ResourceType("ClusterRepository", KopiurPages.GROUP, "v1alpha1", "clusterrepositories", namespaced = false),
    )

  override val words =
    mapOf(
      "snapshot" to "Snapshot", "snapshots" to "Snapshot", "kopiasnap" to "Snapshot", "snapshotpolicy" to "SnapshotPolicy",
      "kopiasp" to "SnapshotPolicy", "snapshotschedule" to "SnapshotSchedule", "kopiasched" to "SnapshotSchedule", "repository" to "Repository",
      "repo" to "Repository", "kopiarepo" to "Repository", "clusterrepository" to "ClusterRepository", "kopiacrepo" to "ClusterRepository",
      "kopiarestore" to "Restore",
    )

  override val lists = KINDS.map { Listed(KopiurPages.GROUP, it.second) }.toSet() + SHARED + Listed(KopiurPages.GROUP, POLICIES)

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
    val policies = async { runCatching { IntegrationReads.listed(kube, versionOf, KopiurPages.GROUP, "SnapshotPolicy", POLICIES) }.getOrNull() }
    val absent = async { policies.await()?.let { gone(schedules.await(), it, kube, versionOf) }.orEmpty() }
    KopiurLists(schedules.await(), snapshots.await(), repositories.await() + shared.await(), restores.await(), maintenances.await(), absent.await()).also { kinds.check() }
  }

  /** The policies the [schedules] name that are not among [policies] nor found by name: a list may hold those of some namespaces only. */
  private suspend fun gone(schedules: List<JsonObject>, policies: List<JsonObject>, kube: KubeClient, versionOf: VersionOf): Set<Ref> = coroutineScope {
    val there = policies.map { it.text("metadata", "namespace") to it.text("metadata", "name") }.toSet()
    schedules
      .mapNotNull(KopiurPages::policyOf)
      .distinct()
      .filter { (it.namespace to it.name) !in there }
      .map { policy -> async { policy.takeIf { isGone(it, kube, versionOf) } } }
      .awaitAll()
      .filterNotNull()
      .toSet()
  }

  /** Whether the API server answers that [policy] does not exist; any other failure does not tell. */
  private suspend fun isGone(policy: Ref, kube: KubeClient, versionOf: VersionOf): Boolean {
    val version = versionOf(KopiurPages.GROUP, policy.kind) ?: return false
    val error = runCatching { kube.raw(KubeClient.collection("/apis/${KopiurPages.GROUP}/$version", POLICIES, policy.namespace) + "/" + ApiPath.segment(policy.name)) }.exceptionOrNull()
    return (error as? KubeApiException)?.code == 404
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
    val late = found(read.schedules, { "SnapshotSchedule" }) { KopiurPages.scheduleTrouble(it, now, KopiurPages.policyOf(it) in read.gone) }
    val restoring = found(read.restores, { "Restore" }) { KopiurPages.restoreTrouble(it, now) }
    val maintaining = found(read.maintenances, { "Maintenance" }) { KopiurPages.maintenanceTrouble(it) }
    return (unusable + failed + late + waiting + restoring + maintaining).sortedWith(compareBy({ it.severity }, { it.namespace }, { it.name }))
  }

  private fun item(kind: String, namespace: String, name: String, message: Txt, failing: Boolean, trouble: String) = AttentionItem.OfModule(this.kind, kind, KopiurPages.GROUP, namespace, name, message, failing, trouble)

  override fun timing(trouble: String): Boolean = trouble == KopiurTrouble.SCHEDULE_LATE || trouble == KopiurTrouble.SCHEDULE_BLOCKED

  /** The Snapshots of a claim, named by the claim they took. */
  override fun covers(of: Covered, read: KopiurLists?, now: Instant): List<Cover> =
    if (of.isCore("PersistentVolumeClaim")) read?.snapshots.orEmpty().filter { KopiurPages.holds(it, "${of.namespace}/${of.name}") }.mapNotNull(KopiurPages::cover) else emptyList()

  /** Kopiur writes each next run on its schedule. */
  override fun runsAhead(read: KopiurLists, now: Instant): List<ComingUp.Run> = KopiurPages.runsAhead(read.schedules.filterNot { KopiurPages.policyOf(it) in read.gone }, now)

  /** A Snapshot's finalizer deletes the kopia snapshot with it, unless its deletionPolicy keeps it. */
  override fun deletes(kind: String, group: String?): ModuleDelete? =
    if (kind == "Snapshot" && group == KopiurPages.GROUP) ModuleDelete(effect = R.string.delete_effect_kopiur_snapshot) else null

  override val reaching: List<Reaching> = listOf(Reaching.each(KopiurPages.GROUP, "Snapshot", "snapshots") { obj, _ -> obj.text("spec", "deletionPolicy") !in KEEPING })

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == KopiurPages.GROUP) KopiurWrites.actions(kind, obj, path) else emptyList()

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = if (group == KopiurPages.GROUP) KopiurPages.of(kind, obj, now) else null

  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? {
    if (of.group != KopiurPages.GROUP) return null
    val obj = of.json()
    return KopiurPages.of(of.kind, obj, Instant.now(), beside(of, obj, kube, versionOf))
  }

  /**
   * What the page lists beside the object: the Snapshots of a schedule or a policy
   * ([KopiurPages.snapshotsOf]) or of a repository ([held]), whether the policy of a schedule is
   * gone, whether the mover Job of a Snapshot or a Restore is still there, which its link opens
   * with its logs, and what mounts the claim a Restore wrote while that claim is there. A read
   * that fails leaves its part empty: the object's own status still tells.
   */
  private suspend fun beside(of: PageObject, obj: JsonObject, kube: KubeClient, versionOf: VersionOf): KopiurPages.Related {
    if (of.kind == "Repository" || of.kind == "ClusterRepository") return KopiurPages.Related(held = held(of.kind, obj, kube, versionOf))
    val namespace = of.namespace ?: return KopiurPages.Related()
    KopiurPages.job(of.kind, obj)?.let { job ->
      return coroutineScope {
        val mounting = async { if (of.kind == "Restore") KopiurPages.written(obj)?.let { uses(it, kube) } else null }
        KopiurPages.Related(job = runCatching { kube.raw(ResourceTypes.forKind("Job")!!.path(job.namespace, job.name)) }.isSuccess, uses = mounting.await())
      }
    }
    val selector = KopiurPages.snapshotsOf(of.kind, of.name) ?: return KopiurPages.Related()
    return coroutineScope {
      val gone = async { of.kind == "SnapshotSchedule" && KopiurPages.policyOf(obj)?.let { isGone(it, kube, versionOf) } == true }
      KopiurPages.Related(snapshots = IntegrationReads.within(kube, versionOf, KopiurPages.GROUP, "Snapshot", "snapshots", namespace, selector), policyGone = gone.await())
    }
  }

  private suspend fun uses(written: KopiurPages.Written, kube: KubeClient): KopiurPages.Uses? =
    runCatching {
        val _ = kube.raw(ResourceTypes.forKind("PersistentVolumeClaim")!!.path(written.namespace, written.claim))
        KopiurPages.uses(written, kube.listPods(written.namespace).items)
      }
      .getOrNull()

  /**
   * The Snapshots that go to the Repository or ClusterRepository [obj] ([KopiurPages.heldBy]),
   * with the SnapshotPolicies that name the repository of a snapshot that has not run yet. Both
   * are listed across the cluster, as a snapshot may name a repository of another namespace; where
   * that is refused, in [KopiurPages.namespacesOf]. Null when no list of snapshots could be read.
   */
  private suspend fun held(kind: String, obj: JsonObject, kube: KubeClient, versionOf: VersionOf): List<JsonObject>? = coroutineScope {
    val namespaces = KopiurPages.namespacesOf(kind, obj)
    suspend fun list(listed: String, plural: String): List<JsonObject>? {
      val version = versionOf(KopiurPages.GROUP, listed) ?: return null
      suspend fun read(namespace: String?) = runCatching { kube.raw(KubeClient.collection("/apis/${KopiurPages.GROUP}/$version", plural, namespace)) }.getOrNull()
      val lists = read(null)?.let(::listOf) ?: namespaces.map { async { read(it) } }.awaitAll().filterNotNull().takeIf { it.isNotEmpty() } ?: return null
      return lists.flatMap { IntegrationReads.items(it, listed) }
    }
    val snapshots = async { list("Snapshot", "snapshots") }
    val policies = async { list("SnapshotPolicy", POLICIES).orEmpty() }
    snapshots.await()?.let { KopiurPages.heldBy(kind, obj, it, policies.await()) }
  }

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
