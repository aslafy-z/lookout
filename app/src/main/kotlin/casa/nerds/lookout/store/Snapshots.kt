package casa.nerds.lookout.store

import casa.nerds.lookout.integrations.IntegrationKind
import android.content.Context
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Saved
import casa.nerds.lookout.integrations.HelmSummary
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.navigation.ObjectKey
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A part of Now whose list may be refused: a tile, or [INTEGRATIONS], the lists of the integrations in use. */
enum class NowTile { NODES, PODS, WARNINGS, APPS, CEPH, INTEGRATIONS }

/** Counts of the Now tiles; each is null until its call answers, or while its list is [NowSummary.refused]. */
@Serializable
data class NowSummary(
  val nodesReady: Int? = null,
  val nodes: Int? = null,
  val podsRunning: Int? = null,
  /** The pods Search finds as failing: one with a problem, or that no node can take. */
  val podsFailing: Int? = null,
  val pods: Int? = null,
  val warningsLastHour: Int? = null,
  /** Null when no Alertmanager is found or it is turned off, or until it answers. */
  val firingAlerts: Int? = null,
  /** How many of [firingAlerts] are critical. */
  val criticalAlerts: Int = 0,
  /** Argo CD applications, and whether one has an item on Now; null until read. */
  val appsSynced: Int? = null,
  val apps: Int? = null,
  val appsWarn: Boolean = false,
  /** Ceph's health without its `HEALTH_` prefix, and how full it is in percent; null until read. */
  val cephHealth: String? = null,
  val cephFill: Int? = null,
  /** etcd's members, or those that answer when etcd has no leader ([etcdNoLeader]); null until read. */
  val etcdMembers: Int? = null,
  val etcdNoLeader: Boolean = false,
  /** Helm releases, and how many of them are deployed; null until read. */
  val helmDeployed: Int? = null,
  val helmReleases: Int? = null,
  val helmWarn: Boolean = false,
  /** Karpenter's NodePools, and how many can launch (Ready, under their limits); null until read. */
  val nodePoolsOk: Int? = null,
  val nodePools: Int? = null,
  /** Cluster Autoscaler's state, its node groups and how many are healthy ([casa.nerds.lookout.kube.ClusterAutoscaler.Read]); null until read. */
  val autoscalerState: String? = null,
  val autoscalerGroups: Int? = null,
  val autoscalerGroupsOk: Int? = null,
  /** The tiles whose list the credentials may not read: each says so in place of a count. */
  val refused: Set<NowTile> = emptySet(),
  /** The credentials may not read the nodes or every namespace: nothing found is not a quiet cluster. Null until known. */
  val limited: Boolean? = null,
) {
  /** Whether nothing to show stands for a quiet cluster: every list Now reads was read whole. */
  val quietKnown: Boolean
    get() = limited == false && refused.isEmpty()

  /** This summary with [tile] marked refused, or not. */
  fun refusing(tile: NowTile, refused: Boolean): NowSummary = copy(refused = if (refused) this.refused + tile else this.refused - tile)

  /**
   * The pods tile: the pods running of the pods that are to run. A pod that finished (phase
   * Succeeded, "Completed") is in neither number, nor is one that was replaced
   * ([KubePod.replaced]) or whose Job is over ([jobsOver]), so "pods running" counts only what runs.
   */
  fun withPods(pods: List<KubePod>, jobsOver: Set<Pair<String, String>> = emptySet()): NowSummary {
    val toRun = pods.filter { it.status.phase != "Succeeded" && !it.replaced && !Attention.ofJobOver(it, jobsOver) }
    return copy(podsRunning = toRun.count { it.status.phase == "Running" }, podsFailing = toRun.count { it.problem != null || it.isUnschedulable }, pods = toRun.size)
  }
}

/** What Now last showed for a cluster, so a cold start opens on it while it reads again. */
@Serializable
data class NowSnapshot(
  val core: List<AttentionItem>?,
  val gitOps: List<AttentionItem>,
  val storage: List<AttentionItem>,
  val firstFailureLog: String?,
  val summary: NowSummary,
  /** Epoch milliseconds of the poll it comes from. */
  val savedAt: Long,
  val certificates: List<AttentionItem> = emptyList(),
  val databases: List<AttentionItem> = emptyList(),
  val claims: List<AttentionItem> = emptyList(),
  val flux: List<AttentionItem> = emptyList(),
  val talos: List<AttentionItem> = emptyList(),
  val etcd: List<AttentionItem> = emptyList(),
  val alerts: List<AttentionItem> = emptyList(),
  val fleet: List<AttentionItem> = emptyList(),
  val helm: List<AttentionItem> = emptyList(),
  val velero: List<AttentionItem> = emptyList(),
  val kopiur: List<AttentionItem> = emptyList(),
  /** What each integration module told. */
  val modules: Map<IntegrationKind, List<AttentionItem>> = emptyMap(),
  val karpenter: List<AttentionItem> = emptyList(),
  val autoscaler: List<AttentionItem> = emptyList(),
  val vpas: List<AttentionItem> = emptyList(),
  val scrapes: List<AttentionItem> = emptyList(),
  /** The admission webhook configurations down past their grace, and when each one down was first read so, by `kind|name`. */
  val webhooks: List<AttentionItem> = emptyList(),
  val webhooksSince: Map<String, Long> = emptyMap(),
  /** When the admission read that left [webhooksSince] was made (epoch milliseconds); null before any. */
  val webhooksAt: Long? = null,
  /** Claims whose volume is nearly full, as the kubelets measured them, and the alerting rules that fail: kept by a background read as Talos is. */
  val volumes: List<AttentionItem> = emptyList(),
  val alertRules: List<AttentionItem> = emptyList(),
  /** The Argo CD app of each failing workload listed, so its item names it from the first frame. */
  val owners: List<SavedOwner> = emptyList(),
  /** The workload [firstFailureLog] was read for. */
  val firstFailureOf: WorkloadRef? = null,
)

/** The Argo CD app [app] (its page) that manages [workload]. */
@Serializable data class SavedOwner(val workload: WorkloadRef, val app: ObjectKey)

/** The events Events last showed for a cluster, for a cold start. */
@Serializable data class EventsSnapshot(val events: List<casa.nerds.lookout.kube.KubeEvent>, val savedAt: Long)

/**
 * The chart of each revision of a cluster's Helm releases, by `Helm.summaryKey`: a stored
 * revision keeps its chart, so a history shows it without a read. Nothing else of a release
 * payload is kept here.
 */
@Serializable data class HelmSnapshot(val charts: Map<String, HelmSummary>)

/** What is kept of each cluster across a restart of the app: its last value, by the cluster's key. */
interface Kept<T> {
  suspend fun read(cluster: String): T?

  suspend fun keep(cluster: String, value: T)
}

/** One encrypted file per cluster in the app's private storage: what a screen last showed. */
class Snapshots<T>(context: Context, name: String, private val serializer: KSerializer<T>, private val box: KeystoreBox = KeystoreBox()) : Kept<T> {
  private val dir = File(context.filesDir, name).apply { mkdirs() }
  private val json = Json { ignoreUnknownKeys = true }
  private val _changes = MutableStateFlow(0)

  /** Moves on every write and every [forget], so a reader on the side (the home-screen widget) knows to read again. */
  val changes: StateFlow<Int> = _changes.asStateFlow()

  override suspend fun keep(cluster: String, value: T) {
    val _ = write(cluster, value)
  }

  override suspend fun read(cluster: String): T? =
    withContext(Dispatchers.IO) {
      // A snapshot from an older build that no longer decodes is just ignored.
      runCatching { json.decodeFromString(serializer, box.open(file(cluster).readBytes()).decodeToString()) }.getOrNull()
    }

  /** Writes [value] whole or not at all: to a file beside it, then moved over it, so a reader or a crash never meets half a file. */
  /** How many times each cluster's snapshot was forgotten: a write that began before the last [forget] is dropped. */
  private val epochs = HashMap<String, Int>()

  /** The [forget]s of [cluster] so far, for a write to say which snapshot it belongs to. */
  fun epoch(cluster: String): Int = synchronized(dir) { epochs[cluster] ?: 0 }

  /**
   * Writes [value] whole or not at all ([writeWhole]). With [epoch], nothing is written once [cluster] was forgotten
   * after that epoch was taken.
   */
  suspend fun write(cluster: String, value: T, epoch: Int? = null) =
    withContext(Dispatchers.IO) {
      runCatching {
        val sealed = box.seal(json.encodeToString(serializer, value).toByteArray())
        synchronized(dir) {
          if (epoch != null && epoch != (epochs[cluster] ?: 0)) return@synchronized
          file(cluster).writeWhole(sealed)
        }
      }.also { _changes.update { it + 1 } }
    }

  fun forget(clusters: Collection<String>) {
    synchronized(dir) {
      clusters.forEach {
        epochs[it] = (epochs[it] ?: 0) + 1
        file(it).deleteWhole()
      }
    }
    _changes.update { it + 1 }
  }

  private fun file(cluster: String): File {
    val digest = MessageDigest.getInstance("SHA-256").digest(cluster.toByteArray())
    return File(dir, digest.take(12).joinToString("") { "%02x".format(it) } + ".enc")
  }
}

/** A value a read gave, and when, kept on disk for a cold start to open on. */
@Serializable data class ReadSnapshot<T>(val value: T, val readAt: Long)

/** The value kept for [cluster] in these snapshots, as a read keeps it ([Saved]). */
fun <T> Snapshots<ReadSnapshot<T>>.savedFor(cluster: String): Saved<T> {
  val snapshots = this
  return object : Saved<T> {
    override suspend fun read(): Loaded<T>? = snapshots.read(cluster)?.let { Loaded(it.value, it.readAt) }

    override fun epoch(): Int = snapshots.epoch(cluster)

    override suspend fun write(value: T, readAt: Long, epoch: Int) {
      snapshots.write(cluster, ReadSnapshot(value, readAt), epoch)
    }
  }
}
