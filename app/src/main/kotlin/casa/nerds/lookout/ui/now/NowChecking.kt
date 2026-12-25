package casa.nerds.lookout.ui.now

import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClusterWatch
import casa.nerds.lookout.kube.TalosItem
import casa.nerds.lookout.kube.TalosRead
import casa.nerds.lookout.ui.integrations.Views
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * What Now shows from before and has not read again yet, at opening or back after a while.
 * [asOf] is the time it was read at. The reads are told apart so each item and tile stops
 * waiting when its own source answers, or fails.
 */
data class NowChecking(
  val asOf: Long? = null,
  /** It comes from a snapshot of an earlier run: its time stands under the headline from the first frame. */
  val saved: Boolean = false,
  val nodes: Boolean = false,
  val pods: Boolean = false,
  /** The runs of the Jobs, without which the items of the pods are not worked out. */
  val jobs: Boolean = false,
  /** The events, which the tile of the warnings counts. */
  val events: Boolean = false,
  val parts: Set<NowPart> = emptySet(),
) {
  /** What the nodes and pods tell. */
  val core: Boolean
    get() = nodes || pods || jobs

  val any: Boolean
    get() = core || events || parts.isNotEmpty()

  /** The time to tell under the headline while something is still as it was then; null once all was read again. */
  val told: Long?
    get() = asOf.takeIf { any }

  /** Whether [item] is still as it was before. */
  fun of(item: AttentionItem): Boolean = sourceOf(item).let { source -> if (source == null) core && item !is AttentionItem.KubeconfigCertificate else source in parts }

  fun of(part: NowPart): Boolean = part in parts

  companion object {
    /**
     * What waits at [now] in a state read at [asOf], before its reads tell each for itself:
     * everything in a snapshot ([saved]) or a state older than [Resource.BEHIND], else nothing.
     */
    fun opening(asOf: Long?, saved: Boolean, now: Long): NowChecking =
      if (asOf != null && (saved || now - asOf > Resource.BEHIND)) NowChecking(asOf, saved, nodes = true, pods = true, jobs = true, events = true, parts = NowPart.all) else NowChecking()

    /** The part of Now that finds [item]; null for the nodes and pods, and for the kubeconfig's own certificate, which no read tells. */
    fun sourceOf(item: AttentionItem): NowPart? =
      when (item) {
        is AttentionItem.FailingWorkload,
        is AttentionItem.FailedJob,
        is AttentionItem.FailingCronJob,
        is AttentionItem.Unschedulable,
        is AttentionItem.NodeNotReady,
        is AttentionItem.NodeCordoned,
        is AttentionItem.NodeClosed,
        is AttentionItem.StuckDeletion,
        is AttentionItem.StuckStarting,
        is AttentionItem.NotReadyWorkload,
        is AttentionItem.ShortWorkload,
        is AttentionItem.EvictedAgain,
        is AttentionItem.RestartsAgain,
        is AttentionItem.KubeconfigCertificate -> null
        is AttentionItem.ServerCertificate -> NowPart.OfWatch(ClusterWatch.CERTIFICATE)
        is AttentionItem.ClocksApart -> NowPart.OfWatch(ClusterWatch.CLOCK)
        is AttentionItem.PendingClaim -> NowPart.OfCluster.CLAIMS
        is AttentionItem.LostClaim -> NowPart.OfCluster.CLAIMS
        is AttentionItem.LeavingClaim -> NowPart.OfCluster.CLAIMS
        is AttentionItem.VolumeFilling -> NowPart.OfCluster.VOLUMES
        is AttentionItem.NodePressure -> NowPart.OfCluster.VOLUMES.takeIf { item.conditions.isEmpty() }
        is AttentionItem.Alert -> NowPart.ALERTS
        is AttentionItem.AlertRules -> NowPart.OfCluster.ALERT_RULES
        is TalosItem -> NowPart.OfTalos(item.read)
        is AttentionItem.OfModule -> NowPart.OfModule(item.integration)
        is AttentionItem.Webhook -> NowPart.OfCluster.WEBHOOKS
        is AttentionItem.ApiDown -> NowPart.OfWatch(ClusterWatch.APIS)
        is AttentionItem.NoControl -> NowPart.OfWatch(ClusterWatch.CONTROL)
        is AttentionItem.NoDns -> NowPart.OfWatch(ClusterWatch.DNS)
        is AttentionItem.StuckNamespace -> NowPart.OfWatch(ClusterWatch.NAMESPACES)
        is AttentionItem.WaitingRequest -> NowPart.OfWatch(ClusterWatch.REQUESTS)
        is AttentionItem.MissedRuns,
        is AttentionItem.EndlessRuns -> NowPart.OfWatch(ClusterWatch.RUNS)
        is AttentionItem.VolumeLeft -> NowPart.OfWatch(ClusterWatch.VOLUMES)
        is AttentionItem.StuckAutoscaler -> NowPart.OfWatch(ClusterWatch.AUTOSCALERS)
        is AttentionItem.NoAddress -> NowPart.OfWatch(ClusterWatch.ADDRESSES)
        is AttentionItem.NotReadyObject -> NowPart.OfWatch(ClusterWatch.OTHER_KINDS)
      }
  }
}

/** Follows the reads behind Now until each answered, for what it kept from [asOf]. Asks for no read itself. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class NowChecks(private val data: ClusterData, private val integrations: Integrations) {

  fun since(asOf: Long, saved: Boolean): Flow<NowChecking> {
    // What takes a moment to be known starts as the first frame had it: waiting in an old state, not in a recent one.
    val opening = NowChecking.opening(asOf, saved, System.currentTimeMillis())
    val core = combine(data.nodes.behind, data.pods.behind, data.jobRuns.behind, data.events.state.map { it.behind(System.currentTimeMillis()) }.onStart { emit(opening.events) }) { nodes, pods, jobs, events -> NowChecking(asOf, saved, nodes, pods, jobs, events) }
    return combine(core, own(), ofIntegrations(), ofTalos().onStart { emit(TALOS intersect opening.parts) }) { c, own, found, talos -> c.copy(parts = own + found + talos) }.distinctUntilChanged()
  }

  private fun waiting(reads: List<Pair<NowPart, Resource<*>>>): Flow<Set<NowPart>> =
    if (reads.isEmpty()) flowOf(emptySet())
    else combine(reads.map { (part, read) -> read.behind.map { part.takeIf { _ -> it } } }) { it.filterNotNull().toSet() }.distinctUntilChanged()

  private fun own() = waiting(listOf(NowPart.OfCluster.CLAIMS to data.pendingClaims, NowPart.OfCluster.VOLUMES to data.volumeUse, NowPart.OfCluster.WEBHOOKS to data.admission, NowPart.OfCluster.ALERT_RULES to data.alertRules) + data.watches.map { (watch, read) -> NowPart.OfWatch(watch) to read })

  /** The integrations in use; all of them until they are found, unless looking for them failed. */
  private fun ofIntegrations(): Flow<Set<NowPart>> =
    combine(integrations.found, integrations.disabled, integrations.problem) { found, disabled, problem ->
        if (found == null) null to (problem != null) else found.filter { it.id !in disabled && !it.unread }.map { it.kind }.toSet() to false
      }
      .distinctUntilChanged()
      .flatMapLatest { (inUse, failed) ->
        when {
          inUse != null -> waiting(data.integrationReads.filterKeys { it in inUse }.mapNotNull { (kind, read) -> PARTS[kind]?.let { it to read } }.distinct())
          failed -> flowOf(emptySet())
          else -> flowOf(PARTS.values.toSet())
        }
      }

  /** What the Talos API tells, with a talosconfig paired: of each machine, known once the nodes are read, and of etcd. */
  private fun ofTalos(): Flow<Set<NowPart>> = data.talosPaired.flatMapLatest { paired ->
    if (!paired) return@flatMapLatest flowOf(emptySet())
    data.nodes.last
      .map { l -> if (l.value == null && l.error == null) null else l.value.orEmpty().filter { it.runsTalos && it.address != null }.map { it.address } to Views.etcdKey(true, l.value, unread = l.error != null) }
      .distinctUntilChanged()
      .flatMapLatest told@{ known ->
        val (machines, etcd) = known ?: return@told flowOf(TALOS)
        waiting(
          machines.flatMap { listOf(NowPart.OfTalos(TalosRead.SERVICES) to data.talosNode(it), NowPart.OfTalos(TalosRead.FLEET) to data.talosNode(it), NowPart.OfTalos(TalosRead.FLEET) to data.talosHealth(it)) } +
            listOfNotNull(etcd?.let { NowPart.OfTalos(TalosRead.ETCD) to data.etcdMembers(it.node) })
        )
      }
  }

  private companion object {
    val TALOS: Set<NowPart> = TalosRead.entries.map { NowPart.OfTalos(it) }.toSet()

    val PARTS: Map<IntegrationKind, NowPart> =
      IntegrationModules.all.flatMap { m -> m.kinds.map { it to NowPart.OfModule(m.kind) } }.toMap()
  }
}
