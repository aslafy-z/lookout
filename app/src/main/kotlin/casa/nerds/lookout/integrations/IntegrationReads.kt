package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.CrossplanePages
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.KopiurPages
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** What Now reads of Crossplane, as JSON: its packages by kind, and the composites of each kind the cluster defines. */
class CrossplaneLists(val packages: List<Pair<String, List<JsonObject>>>, val composites: List<Pair<ResourceType, List<JsonObject>>>)

/** The lists of integration kinds Now reads, each at the version Lookout knows that the cluster serves ([VersionOf]). */
object IntegrationReads {
  private const val DEFINITIONS = "compositeresourcedefinitions"

  /**
   * Every object of the [kind] of [group], served as [plural], the credentials may read, as
   * JSON; one of the whole cluster when not [namespaced]. None when the cluster serves the kind at no version Lookout knows: what the
   * code cannot read is skipped, not failed.
   */
  suspend fun listed(kube: KubeClient, versionOf: VersionOf, group: String, kind: String, plural: String, namespaced: Boolean = true): List<JsonObject> {
    val version = versionOf(group, kind) ?: return emptyList()
    return kube.access.list(Listed(group, plural, namespaced)) { namespace -> items(kube.raw(KubeClient.collection("/apis/$group/$version", plural, namespace))) }
  }

  /** The lists of Flux Now reads, as JSON: what it deploys, and by kind the [sources] it deploys from. */
  data class FluxLists(val kustomizations: List<JsonObject>, val releases: List<JsonObject>, val sources: List<Pair<String, List<JsonObject>>>)

  /** The kinds of Flux sources, with their plurals. */
  val FLUX_SOURCES = listOf("GitRepository" to "gitrepositories", "OCIRepository" to "ocirepositories", "Bucket" to "buckets", "HelmRepository" to "helmrepositories", "HelmChart" to "helmcharts")

  /**
   * The Flux Kustomizations, HelmReleases and their sources, each read on its own: a cluster may
   * run Flux without its helm-controller, and a kind gone since discovery (404) leaves the others.
   */
  suspend fun flux(kube: KubeClient, versionOf: VersionOf): FluxLists = coroutineScope {
    val kinds = Kinds()
    val kustomizations = async { kept(kinds, kube, versionOf, IntegrationPages.FLUX_KUSTOMIZE, "Kustomization", "kustomizations") }
    val releases = async { kept(kinds, kube, versionOf, IntegrationPages.FLUX_HELM, "HelmRelease", "helmreleases") }
    val sources = FLUX_SOURCES.map { (kind, plural) -> async { kind to kept(kinds, kube, versionOf, IntegrationPages.FLUX_SOURCE, kind, plural) } }
    FluxLists(kustomizations.await(), releases.await(), sources.awaitAll()).also { kinds.check() }
  }

  /** The lists of Velero Now reads, as JSON. */
  data class VeleroLists(val schedules: List<JsonObject>, val backups: List<JsonObject>, val locations: List<JsonObject>, val restores: List<JsonObject>)

  /** The kinds of Velero Now reads, with their plurals, in the order of [VeleroLists]. */
  val VELERO = listOf("Schedule" to "schedules", "Backup" to "backups", "BackupStorageLocation" to "backupstoragelocations", "Restore" to "restores")

  /** Velero's Schedules, Backups, BackupStorageLocations and Restores, each read on its own. */
  suspend fun velero(kube: KubeClient, versionOf: VersionOf): VeleroLists = coroutineScope {
    val kinds = Kinds()
    val (schedules, backups, locations, restores) = VELERO.map { (kind, plural) -> async { kept(kinds, kube, versionOf, VeleroPages.GROUP, kind, plural) } }
    VeleroLists(schedules.await(), backups.await(), locations.await(), restores.await()).also { kinds.check() }
  }

  /** The lists of Kopiur Now reads, as JSON: its Repositories and ClusterRepositories in one. */
  data class KopiurLists(val schedules: List<JsonObject>, val snapshots: List<JsonObject>, val repositories: List<JsonObject>, val restores: List<JsonObject>, val maintenances: List<JsonObject>)

  /** The namespaced kinds of Kopiur Now reads, with their plurals, in the order of [KopiurLists]. */
  val KOPIUR = listOf("SnapshotSchedule" to "snapshotschedules", "Snapshot" to "snapshots", "Repository" to "repositories", "Restore" to "restores", "Maintenance" to "maintenances")

  /** Kopiur's ClusterRepositories, which have no namespace. */
  val KOPIUR_SHARED = Listed(KopiurPages.GROUP, "clusterrepositories", namespaced = false)

  /** Kopiur's SnapshotSchedules, Snapshots, Repositories, ClusterRepositories, Restores and Maintenances, each read on its own. */
  suspend fun kopiur(kube: KubeClient, versionOf: VersionOf): KopiurLists = coroutineScope {
    val kinds = Kinds()
    val (schedules, snapshots, repositories, restores, maintenances) = KOPIUR.map { (kind, plural) -> async { kept(kinds, kube, versionOf, KopiurPages.GROUP, kind, plural) } }
    // A ClusterRepository is read whole or not at all: credentials that may not list them skip them, and the access keeps the refusal.
    val shared =
      async {
        runCatching { gone404 { versionOf(KopiurPages.GROUP, "ClusterRepository")?.let { v -> kube.access.list(KOPIUR_SHARED) { items(kube.raw("/apis/${KopiurPages.GROUP}/$v/clusterrepositories")) } }.orEmpty() } }.getOrDefault(emptyList())
      }
    KopiurLists(schedules.await(), snapshots.await(), repositories.await() + shared.await(), restores.await(), maintenances.await()).also { kinds.check() }
  }

  /** The packages of Crossplane Now reads, with their plurals. */
  val CROSSPLANE_PACKAGES = listOf("Provider" to "providers", "Function" to "functions", "Configuration" to "configurations")

  /** Crossplane's own lists, all of the whole cluster. */
  val CROSSPLANE = (listOf(CrossplanePages.API to DEFINITIONS) + CROSSPLANE_PACKAGES.map { CrossplanePages.PACKAGES to it.second }).map { (group, plural) -> Listed(group, plural, namespaced = false) }

  /**
   * Crossplane's packages, and the composites of every kind a definition makes: the definitions
   * say which kinds those are, so only they are listed, not the hundreds a provider brings.
   */
  suspend fun crossplane(kube: KubeClient, versionOf: VersionOf): CrossplaneLists = coroutineScope {
    val kinds = Kinds()
    val packages = CROSSPLANE_PACKAGES.map { (kind, plural) -> async { kind to kept(kinds, kube, versionOf, CrossplanePages.PACKAGES, kind, plural, namespaced = false) } }
    val types = kept(kinds, kube, versionOf, CrossplanePages.API, "CompositeResourceDefinition", DEFINITIONS, namespaced = false).mapNotNull(Crossplane::type)
    val composites =
      types.map { type ->
        async {
          val items =
            try {
              gone404 { kube.access.list(Listed(type)) { namespace -> items(kube.raw(KubeClient.collection("/apis/${type.group}/${type.version}", type.plural, namespace))) }.also { kinds.answered = true } }
            } catch (e: ListRefusedException) {
              kinds.refusals += e
              emptyList()
            }
          type to items
        }
      }
    CrossplaneLists(packages.awaitAll(), composites.awaitAll()).also { kinds.check() }
  }

  /**
   * The kinds of one read of several: those the credentials refused, and whether one answered.
   * A read with some kinds refused keeps the others; [casa.nerds.lookout.kube.Access] keeps the
   * refusals, which Now counts as a part of that integration it could not read.
   */
  private class Kinds {
    val refusals = CopyOnWriteArrayList<ListRefusedException>()
    @Volatile var answered = false

    /** Fails as refused when a kind was refused and none the cluster serves answered. */
    fun check() {
      if (!answered && refusals.isNotEmpty()) throw refusals.first()
    }
  }

  /**
   * One kind of a read of several, none when the cluster does not serve it or the credentials
   * may not list it, so the others still count; [kinds] keeps what happened.
   */
  private suspend fun kept(kinds: Kinds, kube: KubeClient, versionOf: VersionOf, group: String, kind: String, plural: String, namespaced: Boolean = true): List<JsonObject> {
    if (versionOf(group, kind) == null) return emptyList()
    return try {
      gone404 { listed(kube, versionOf, group, kind, plural, namespaced).also { kinds.answered = true } }
    } catch (e: ListRefusedException) {
      kinds.refusals += e
      emptyList()
    }
  }

  private suspend fun gone404(read: suspend () -> List<JsonObject>): List<JsonObject> =
    try {
      read()
    } catch (e: KubeApiException) {
      if (e.code == 404) emptyList() else throw e
    }

  private fun items(list: JsonObject): List<JsonObject> = (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
}
