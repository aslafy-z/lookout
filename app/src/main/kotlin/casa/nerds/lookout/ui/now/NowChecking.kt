package casa.nerds.lookout.ui.now

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.ui.integrations.Views
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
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
  /** Whether the items and tiles say it: not in the first moment, so a quick answer changes nothing. */
  val shown: Boolean = false,
) {
  /** What the nodes and pods tell. */
  val core: Boolean
    get() = nodes || pods || jobs

  val any: Boolean
    get() = core || events || parts.isNotEmpty()

  /** The time to tell under the headline while something is still as it was then; null once all was read again. */
  val told: Long?
    get() = asOf.takeIf { any && (shown || saved) }

  /** Whether [item] is still as it was before. */
  fun of(item: AttentionItem): Boolean = shown && sourceOf(item).let { source -> if (source == null) core && item !is AttentionItem.KubeconfigCertificate else source in parts }

  fun of(part: NowPart): Boolean = shown && part in parts

  companion object {
    /** The part of Now that finds [item]; null for the nodes and pods, and for the kubeconfig's own certificate, which no read tells. */
    fun sourceOf(item: AttentionItem): NowPart? =
      when (item) {
        is AttentionItem.FailingWorkload,
        is AttentionItem.FailedJob,
        is AttentionItem.FailingCronJob,
        is AttentionItem.Unschedulable,
        is AttentionItem.NodeNotReady,
        is AttentionItem.NodePressure,
        is AttentionItem.NodeCordoned,
        is AttentionItem.StuckDeletion,
        is AttentionItem.StuckStarting,
        is AttentionItem.NotReadyWorkload,
        is AttentionItem.ShortWorkload,
        is AttentionItem.KubeconfigCertificate -> null
        is AttentionItem.PendingClaim -> NowPart.CLAIMS
        is AttentionItem.VolumeFilling -> NowPart.VOLUMES
        is AttentionItem.Alert -> NowPart.ALERTS
        is AttentionItem.AlertRules -> NowPart.ALERT_RULES
        is AttentionItem.TalosServices -> NowPart.TALOS
        is AttentionItem.TalosTime,
        is AttentionItem.TalosStage,
        is AttentionItem.TalosDrift -> NowPart.FLEET
        is AttentionItem.Etcd -> NowPart.ETCD
        is AttentionItem.Flux -> NowPart.FLUX
        is AttentionItem.Velero -> NowPart.VELERO
        is AttentionItem.OfModule -> NowPart.of(item.integration)
        is AttentionItem.Kopiur -> NowPart.KOPIUR
        is AttentionItem.HelmRelease -> NowPart.HELM
        is AttentionItem.GitOpsApp,
        is AttentionItem.ArgoUnderWay -> NowPart.GIT_OPS
        is AttentionItem.Storage -> NowPart.STORAGE
        is AttentionItem.Certificate -> NowPart.CERTIFICATES
        is AttentionItem.Database -> NowPart.DATABASES
        is AttentionItem.NodePool,
        is AttentionItem.NodeClaim -> NowPart.KARPENTER
        is AttentionItem.ClusterAutoscaler,
        is AttentionItem.NodeGroupBackoff -> NowPart.AUTOSCALER
        is AttentionItem.OomBelowTarget -> NowPart.VPAS
        is AttentionItem.Scrape -> NowPart.SCRAPES
        is AttentionItem.Webhook -> NowPart.WEBHOOKS
      }
  }
}

/** Follows the reads behind Now until each answered, for what it kept from [asOf]. Asks for no read itself. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class NowChecks(private val data: ClusterData, private val integrations: Integrations) {

  fun since(asOf: Long, saved: Boolean): Flow<NowChecking> {
    val core = combine(data.nodes.behind, data.pods.behind, data.jobRuns.behind, data.events.state.map { it.behind(System.currentTimeMillis()) }) { nodes, pods, jobs, events -> NowChecking(asOf, saved, nodes, pods, jobs, events) }
    val shown = flow {
      emit(false)
      delay(QUIET)
      emit(true)
    }
    // Whether Talos is paired takes a moment to be known: the other sources do not wait for it.
    return combine(core, own(), ofIntegrations(), ofTalos().onStart { emit(emptySet()) }, shown) { c, own, found, talos, s -> c.copy(parts = own + found + talos, shown = s) }.distinctUntilChanged()
  }

  private fun waiting(reads: List<Pair<NowPart, Resource<*>>>): Flow<Set<NowPart>> =
    if (reads.isEmpty()) flowOf(emptySet())
    else combine(reads.map { (part, read) -> read.behind.map { part.takeIf { _ -> it } } }) { it.filterNotNull().toSet() }.distinctUntilChanged()

  private fun own() = waiting(listOf(NowPart.CLAIMS to data.pendingClaims, NowPart.VOLUMES to data.volumeUse, NowPart.WEBHOOKS to data.admission, NowPart.ALERT_RULES to data.alertRules))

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
          machines.flatMap { listOf(NowPart.TALOS to data.talosNode(it), NowPart.FLEET to data.talosNode(it), NowPart.FLEET to data.talosHealth(it)) } +
            etcd?.let { listOf(NowPart.ETCD to data.etcdMembers(it.node), NowPart.ETCD to data.etcdAlarms(it.node)) }.orEmpty()
        )
      }
  }

  private companion object {
    /** How long the first answers are waited for before anything says it is being checked, in ms. */
    const val QUIET = 500L

    val TALOS = setOf(NowPart.TALOS, NowPart.FLEET, NowPart.ETCD)

    val PARTS =
      mapOf(
        IntegrationKind.ALERTMANAGER to NowPart.ALERTS,
        IntegrationKind.ARGO_CD to NowPart.GIT_OPS,
        IntegrationKind.ROOK_CEPH to NowPart.STORAGE,
        IntegrationKind.CERT_MANAGER to NowPart.CERTIFICATES,
        IntegrationKind.CLOUDNATIVE_PG to NowPart.DATABASES,
        IntegrationKind.VERTICAL_POD_AUTOSCALER to NowPart.VPAS,
        IntegrationKind.FLUX to NowPart.FLUX,
        IntegrationKind.VELERO to NowPart.VELERO,
        IntegrationKind.KOPIUR to NowPart.KOPIUR,
        IntegrationKind.KARPENTER to NowPart.KARPENTER,
        IntegrationKind.CLUSTER_AUTOSCALER to NowPart.AUTOSCALER,
        IntegrationKind.PROMETHEUS_OPERATOR to NowPart.SCRAPES,
        IntegrationKind.VM_OPERATOR to NowPart.SCRAPES,
        IntegrationKind.HELM to NowPart.HELM,
      ) + IntegrationModules.all.associate { it.kind to NowPart.of(it) }
  }
}
