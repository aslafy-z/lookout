package casa.nerds.lookout.ui.now

import casa.nerds.lookout.integrations.IntegrationModule
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.TalosRead

/** The parts of Now a snapshot saves beside the nodes and pods, each made again by a read of its own; [module] is the integration whose module tells it, [talos] the read of the Talos API. */
enum class NowPart(val module: IntegrationKind? = null, val talos: TalosRead? = null) {
  CLAIMS,
  TALOS(talos = TalosRead.SERVICES),
  ETCD(talos = TalosRead.ETCD),
  ALERTS(IntegrationKind.ALERTMANAGER),
  FLEET(talos = TalosRead.FLEET),
  WEBHOOKS,
  ARGO_CD(IntegrationKind.ARGO_CD),
  ROOK_CEPH(IntegrationKind.ROOK_CEPH),
  KARPENTER(IntegrationKind.KARPENTER),
  CLUSTER_AUTOSCALER(IntegrationKind.CLUSTER_AUTOSCALER),
  VERTICAL_POD_AUTOSCALER(IntegrationKind.VERTICAL_POD_AUTOSCALER),
  PROMETHEUS_OPERATOR(IntegrationKind.PROMETHEUS_OPERATOR),
  CLOUDNATIVE_PG(IntegrationKind.CLOUDNATIVE_PG),
  FLUX(IntegrationKind.FLUX),
  CERT_MANAGER(IntegrationKind.CERT_MANAGER),
  VELERO(IntegrationKind.VELERO),
  KOPIUR(IntegrationKind.KOPIUR),
  CROSSPLANE(IntegrationKind.CROSSPLANE),
  HELM(IntegrationKind.HELM),
  VOLUMES,
  ALERT_RULES;

  companion object {
    /** The part [module] tells. */
    fun of(module: IntegrationModule<*>): NowPart = of(module.kind)

    /** The part the module of [kind] tells; each module has one. */
    fun of(kind: IntegrationKind): NowPart = entries.first { it.module == kind }

    /** The part [read] tells; each read has one. */
    fun of(read: TalosRead): NowPart = entries.first { it.talos == read }
  }
}

/** This state with [part] told by a read of this run, no longer as the snapshot saved it. */
fun NowUiState.Ready.read(part: NowPart): NowUiState.Ready = if (part in saved || part !in told) copy(saved = saved - part, told = told + part) else this

/**
 * This state once the nodes and pods were read and worked out into [items] at [at]. When the
 * cluster failed while parts of the snapshot showed ([failedMeanwhile]), the parts not read
 * again since are older than its return: their items and tiles go, unknown until their reads
 * answer. Otherwise they stay until then, which is what a cold start opens on.
 */
fun NowUiState.Ready.assessed(items: List<AttentionItem>, at: Long, failedMeanwhile: Boolean): NowUiState.Ready {
  val live = copy(core = items.withMessagesOf(core), savedAt = null, readAt = at)
  return if (failedMeanwhile) live.without(saved) else live
}

/** This state without what the snapshot saved of [parts]. */
private fun NowUiState.Ready.without(parts: Set<NowPart>): NowUiState.Ready =
  parts.fold(copy(saved = saved - parts)) { s, part ->
    val m = s.summary
    when (part) {
      NowPart.CLAIMS -> s.copy(claims = emptyList())
      NowPart.TALOS -> s.copy(talos = emptyList())
      NowPart.ETCD -> s.copy(etcdTrouble = emptyList(), summary = m.copy(etcdMembers = null, etcdNoLeader = false))
      NowPart.ALERTS -> s.copy(alerts = emptyList(), summary = m.copy(firingAlerts = null, criticalAlerts = 0))
      NowPart.FLEET -> s.copy(fleet = emptyList())
      NowPart.WEBHOOKS -> s.copy(webhooks = emptyList())
      NowPart.ARGO_CD,
      NowPart.ROOK_CEPH,
      NowPart.KARPENTER,
      NowPart.CLUSTER_AUTOSCALER,
      NowPart.VERTICAL_POD_AUTOSCALER,
      NowPart.PROMETHEUS_OPERATOR,
      NowPart.CLOUDNATIVE_PG,
      NowPart.FLUX,
      NowPart.CERT_MANAGER,
      NowPart.VELERO,
      NowPart.KOPIUR,
      NowPart.CROSSPLANE,
      NowPart.HELM -> setOfNotNull(part.module).let { s.copy(modules = s.modules - it, certificatesAhead = s.certificatesAhead - it, changes = s.changes - it, tiles = s.tiles.mapValues { (k, tile) -> if (k in it) tile.copy(value = null) else tile }) }
      NowPart.VOLUMES -> s.copy(volumes = emptyList(), volumesAhead = emptyList())
      NowPart.ALERT_RULES -> s.copy(alertRules = emptyList())
    }
  }

/**
 * These items with the scheduler's message the same pod had in [shown] (the snapshot, or the read
 * before) where they carry none yet: the pods' table lines have no message, which comes once the
 * pods are read whole. Its row keeps its words and its height in between. A replacement pod starts
 * with none; a pod that is not read whole again (past the pods read whole per poll, or its read
 * failed) keeps its own last message.
 */
internal fun List<AttentionItem>.withMessagesOf(shown: List<AttentionItem>?): List<AttentionItem> {
  val messages = shown.orEmpty().filterIsInstance<AttentionItem.Unschedulable>().mapNotNull { u -> u.message?.let { u.said to it } }.toMap()
  if (messages.isEmpty()) return this
  return map { item -> if (item is AttentionItem.Unschedulable && item.message == null) messages[item.said]?.let { item.copy(message = it) } ?: item else item }
}

/** The workload and the pod the scheduler's message is read from. */
private val AttentionItem.Unschedulable.said
  get() = workload to pods.firstOrNull()?.metadata?.let { it.namespace to it.name }
