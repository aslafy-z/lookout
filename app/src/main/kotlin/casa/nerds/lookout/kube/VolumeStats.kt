package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Series
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The part of a kubelet's `stats/summary` that tells what each pod uses and waits for, what its volumes hold and how full its own disks are. */
@Serializable data class StatsSummary(val node: SummaryNode = SummaryNode(), val pods: List<PodStats> = emptyList())

@Serializable data class SummaryNode(val nodeName: String = "", val startTime: String? = null, val fs: NodeFs? = null, val runtime: NodeRuntime? = null, val cpu: StatsCpu? = null, val memory: StatsMemory? = null, val io: StatsIo? = null)

@Serializable data class NodeRuntime(val imageFs: NodeFs? = null)

@Serializable data class NodeFs(val availableBytes: Long? = null, val capacityBytes: Long? = null, val usedBytes: Long? = null, val inodesFree: Long? = null, val inodes: Long? = null)

@Serializable
data class PodStats(
  val podRef: StatsPodRef = StatsPodRef(),
  val volume: List<VolumeStat> = emptyList(),
  val memory: StatsMemory? = null,
  val cpu: StatsCpu? = null,
  val io: StatsIo? = null,
  @SerialName("ephemeral-storage") val ephemeral: StatsDisk? = null,
  val containers: List<StatsContainer> = emptyList(),
)

/** One container of a pod: [rootfs] is the layer it writes over its image. */
@Serializable data class StatsContainer(val rootfs: StatsDisk? = null)

@Serializable data class StatsMemory(val workingSetBytes: Long? = null, val psi: Psi? = null)

@Serializable data class StatsCpu(val usageNanoCores: Long? = null, val psi: Psi? = null)

@Serializable data class StatsIo(val psi: Psi? = null)

/** The pressure stall on one resource: [some] counts the time at least one process waited for it. */
@Serializable data class Psi(val some: Stall? = null)

/** A share of the last 300 seconds, 0 to 100. */
@Serializable data class Stall(val avg300: Double? = null)

@Serializable data class StatsDisk(val usedBytes: Long? = null)

@Serializable data class StatsPodRef(val name: String = "", val namespace: String = "")

/** One volume of a pod as the kubelet measures its filesystem; [pvcRef] names the claim it comes from, if any. */
@Serializable
data class VolumeStat(
  val name: String = "",
  val usedBytes: Long? = null,
  val capacityBytes: Long? = null,
  val availableBytes: Long? = null,
  val inodesUsed: Long? = null,
  val inodes: Long? = null,
  val pvcRef: StatsPvcRef? = null,
)

@Serializable data class StatsPvcRef(val name: String = "", val namespace: String = "")

/**
 * How full the volume of one claim is, as the kubelet of [node] measured it through [pod], one
 * of the running [pods] that mount it there. [shared] is a volume whose filesystem is far larger
 * than the claim (a local path or a host path on the node's own disk): its fill is the disk's.
 * [store] is the metrics store it was read from, which knows of no pod and not always of the node;
 * null when the kubelet told it.
 */
data class ClaimFill(
  val namespace: String,
  val claim: String,
  val usedBytes: Long,
  val capacityBytes: Long,
  val inodesUsed: Long?,
  val inodes: Long?,
  val node: String,
  val pod: String,
  val pods: List<String>,
  val shared: Boolean,
  val store: String? = null,
) {
  /** What is used of the filesystem, 0 to 100, as the kubelet's own `used / capacity`. */
  val percent: Double
    get() = usedBytes * 100.0 / capacityBytes

  /** What is used of the inodes, 0 to 100; null where the filesystem counts none. */
  val inodePercent: Double?
    get() = if (inodesUsed != null && inodes != null && inodes > 0) inodesUsed * 100.0 / inodes else null
}

/**
 * What the kubelets said of the claims' volumes: [fills] by `namespace/name`. [refused] is true
 * when the credentials may not read the kubelets through the API server (`nodes/proxy`, get), or
 * may not list the nodes or the claims. [unread] are the nodes that did not answer. [disks] are
 * those of each machine, by its name, [waits] what each pod waits for, by `namespace/name`,
 * [starts] when each machine last started, by its name.
 */
data class VolumeUse(val fills: Map<String, ClaimFill> = emptyMap(), val refused: Boolean = false, val unread: List<String> = emptyList(), val disks: Map<String, NodeDisks> = emptyMap(), val waits: Map<String, Waits> = emptyMap(), val starts: Map<String, Instant> = emptyMap()) {
  fun of(namespace: String, claim: String): ClaimFill? = fills["$namespace/$claim"]

  /** No kubelet may be asked and nothing else told a fill: a full volume would not be known. */
  val unmeasured: Boolean
    get() = refused && fills.isEmpty()
}

/** What the metrics store named [store] answers to [Prom.VOLUMES][casa.nerds.lookout.integrations.Prom.VOLUMES]. */
class StoredVolumes(val store: String, val series: List<Series>)

object VolumeStats {

  /** A volume whose filesystem holds more than this many times its claim shares a larger disk. */
  const val SHARED_FACTOR = 2

  /** Kubelets asked at once. */
  const val PARALLEL = 4

  /** A kubelet that has not answered in this long is left out of this read. */
  const val NODE_TIMEOUT = 15_000L

  fun path(node: String): String = "/api/v1/nodes/${java.net.URLEncoder.encode(node, "UTF-8")}/proxy/stats/summary"

  /**
   * The fill of each claim of [claims] mounted on [nodes], one kubelet summary per node, at most
   * [PARALLEL] at once. The first node is asked alone: a refusal there (403) is the refusal of
   * them all, and no other node is asked. A node that fails otherwise or does not answer in
   * [NODE_TIMEOUT] ms is listed in [VolumeUse.unread] and the others still count.
   */
  suspend fun read(kube: KubeClient, nodes: List<String>, claims: List<Claim>): VolumeUse {
    if (nodes.isEmpty()) return VolumeUse(refused = true)
    val summaries = mutableListOf<StatsSummary>()
    val unread = mutableListOf<String>()
    suspend fun ask(node: String): Result<StatsSummary?> =
      try {
        Result.success(withTimeoutOrNull(NODE_TIMEOUT) { kube.get(path(node), StatsSummary.serializer()) })
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Result.failure(e)
      }
    val first = ask(nodes.first())
    if ((first.exceptionOrNull() as? KubeApiException)?.code == FORBIDDEN) return VolumeUse(refused = true)
    val rest = Semaphore(PARALLEL).let { gate -> coroutineScope { nodes.drop(1).map { n -> async { gate.withPermit { ask(n) } } }.awaitAll() } }
    (listOf(first) + rest).zip(nodes).forEach { (answer, node) ->
      val summary = answer.getOrNull()
      if (summary == null) unread += node else summaries += summary.withNode(node)
    }
    val disks = summaries.mapNotNull { s -> NodeDisks.of(s)?.let { s.node.nodeName to it } }.toMap()
    return VolumeUse(fills(summaries, claims), unread = unread, disks = disks, waits = summaries.flatMap { Waits.byPod(it).entries }.associate { it.toPair() }, starts = summaries.mapNotNull { s -> MachineStart.of(s)?.let { s.node.nodeName to it } }.toMap())
  }

  /**
   * The fill of each claim in [summaries], joined with [claims] for their size. Pods that share
   * a claim report the same filesystem: the first by node, then pod, is kept, and every pod is
   * named. A volume that reports no size (a type without stats) is left out.
   */
  fun fills(summaries: List<StatsSummary>, claims: List<Claim>): Map<String, ClaimFill> {
    val sizes = sizes(claims)
    val seen =
      summaries
        .flatMap { s -> s.pods.flatMap { p -> p.volume.mapNotNull { v -> v.pvcRef?.let { ref -> Triple(s.node.nodeName, p.podRef, v to ref) } } } }
        .filter { (_, _, vr) -> (vr.first.capacityBytes ?: 0) > 0 && vr.first.usedBytes != null }
        .groupBy { (_, _, vr) -> "${vr.second.namespace}/${vr.second.name}" }
    return seen.mapValues { (key, reports) ->
      val sorted = reports.sortedWith(compareBy({ it.first }, { it.second.name }))
      val (node, pod, vr) = sorted.first()
      val (v, ref) = vr
      ClaimFill(
        namespace = ref.namespace,
        claim = ref.name,
        usedBytes = v.usedBytes!!,
        capacityBytes = v.capacityBytes!!,
        inodesUsed = v.inodesUsed,
        inodes = v.inodes,
        node = node,
        pod = pod.name,
        pods = sorted.map { it.second.name }.distinct(),
        shared = shared(v.capacityBytes, sizes[key]),
      )
    }
  }

  /**
   * [use] with the claims of [claims] no kubelet told of, as the metrics store measured them last.
   * It is asked ([ask], null without a store) only when the kubelets are refused or one did not
   * answer; one that fails leaves [use] as it is.
   */
  suspend fun completed(use: VolumeUse, claims: List<Claim>, ask: suspend () -> StoredVolumes?): VolumeUse {
    if (!use.refused && use.unread.isEmpty()) return use
    val stored =
      try {
        ask()
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
    return if (stored == null) use else use.copy(fills = fills(stored, claims) + use.fills)
  }

  /** The fill of each claim of [claims] that [stored] measured, on the first of its nodes by name. */
  private fun fills(stored: StoredVolumes, claims: List<Claim>): Map<String, ClaimFill> {
    val sizes = sizes(claims)
    val measured = stored.series.groupBy { "${it.labels["namespace"]}/${it.labels["persistentvolumeclaim"]}" }.filterKeys { it in sizes }
    return measured
      .mapNotNull { (key, series) ->
        val (node, of) = series.groupBy { it.labels["node"].orEmpty() }.minBy { it.key }
        val last = of.mapNotNull { s -> s.points.lastOrNull()?.let { s.labels["__name__"].orEmpty().removePrefix(STORED) to it.value.toLong() } }.toMap()
        val capacity = last["capacity_bytes"]?.takeIf { it > 0 } ?: return@mapNotNull null
        ClaimFill(
          namespace = key.substringBefore('/'),
          claim = key.substringAfter('/'),
          usedBytes = last["used_bytes"] ?: return@mapNotNull null,
          capacityBytes = capacity,
          inodesUsed = last["inodes_used"],
          inodes = last["inodes"],
          node = node,
          pod = "",
          pods = emptyList(),
          shared = shared(capacity, sizes[key]),
          store = stored.store,
        )
      }
      .associateBy { "${it.namespace}/${it.claim}" }
  }

  /** What each of [claims] was given, by `namespace/name`. */
  private fun sizes(claims: List<Claim>): Map<String, Long?> = claims.associate { "${it.metadata.namespace}/${it.metadata.name}" to it.status.capacity["storage"]?.let(NodeUsageParse::bytes)?.toLong() }

  private fun shared(capacity: Long, size: Long?): Boolean = size != null && size > 0 && capacity > size * SHARED_FACTOR

  /** A summary names its node; one that does not takes the node it was asked of. */
  private fun StatsSummary.withNode(node: String) = if (this.node.nodeName.isEmpty()) copy(node = this.node.copy(nodeName = node)) else this

  /** What the names of the kubelet's metrics of a volume start with. */
  private const val STORED = "kubelet_volume_stats_"

  private const val FORBIDDEN = 403
}
