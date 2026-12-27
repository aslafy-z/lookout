package casa.nerds.lookout.ui.now

import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClusterWatch
import casa.nerds.lookout.kube.TalosRead

/** The parts of Now a snapshot saves beside the nodes and pods, each made again by a read of its own. */
sealed interface NowPart {
  /** What a read of the cluster itself tells. */
  enum class OfCluster : NowPart {
    CLAIMS,
    WEBHOOKS,
    VOLUMES,
    ALERT_RULES,
  }

  /** What the list [watch] tells. */
  data class OfWatch(val watch: ClusterWatch) : NowPart

  /** What [read] of the Talos API tells. */
  data class OfTalos(val read: TalosRead) : NowPart

  /** What the module of the integration [module] tells. */
  data class OfModule(val module: IntegrationKind) : NowPart

  companion object {
    /** Every part, those of the modules as [IntegrationModules] lists them. */
    val all: Set<NowPart> by lazy { OfCluster.entries.toSet<NowPart>() + ClusterWatch.entries.map { OfWatch(it) } + TalosRead.entries.map { OfTalos(it) } + IntegrationModules.all.map { OfModule(it.kind) } }

    /** The part that tells the firing alerts. */
    val ALERTS: NowPart by lazy { OfModule(IntegrationModules.alerting.first().kind) }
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

/** When what a background read leaves out was read, while an item of it still shows as the snapshot saved it; null once all of it is of this run. */
val NowUiState.Ready.heldSince: Long?
  get() =
    appReadAt.takeIf {
      listOf<Pair<NowPart, List<AttentionItem>>>(
          NowPart.OfCluster.VOLUMES to volumes,
          NowPart.OfCluster.ALERT_RULES to alertRules,
          NowPart.OfTalos(TalosRead.SERVICES) to talos,
          NowPart.OfTalos(TalosRead.FLEET) to fleet,
          NowPart.OfTalos(TalosRead.ETCD) to etcdTrouble,
        )
        .any { (part, items) -> part in saved && items.isNotEmpty() }
    }

/** This state without what the snapshot saved of [parts]. */
private fun NowUiState.Ready.without(parts: Set<NowPart>): NowUiState.Ready =
  parts.fold(copy(saved = saved - parts)) { s, part ->
    when (part) {
      NowPart.OfCluster.CLAIMS -> s.copy(claims = emptyList())
      NowPart.OfCluster.WEBHOOKS -> s.copy(webhooks = emptyList())
      NowPart.OfCluster.VOLUMES -> s.copy(volumes = emptyList(), volumesAhead = emptyList(), volumesUnmeasured = false)
      NowPart.OfCluster.ALERT_RULES -> s.copy(alertRules = emptyList())
      is NowPart.OfWatch -> s.copy(watches = s.watches - part.watch)
      is NowPart.OfTalos ->
        when (part.read) {
          TalosRead.SERVICES -> s.copy(talos = emptyList())
          TalosRead.FLEET -> s.copy(fleet = emptyList())
          TalosRead.ETCD -> s.copy(etcdTrouble = emptyList(), summary = s.summary.copy(etcdMembers = null, etcdNoLeader = false))
        }
      is NowPart.OfModule -> s.without(part.module)
    }
  }

/** This state without what the module of [kind] told; its tile stays, without a value. */
private fun NowUiState.Ready.without(kind: IntegrationKind): NowUiState.Ready {
  val rest = copy(modules = modules - kind, certificatesAhead = certificatesAhead - kind, changes = changes - kind, tiles = tiles.mapValues { (k, tile) -> if (k == kind) tile.copy(value = null) else tile })
  return if (NowPart.OfModule(kind) == NowPart.ALERTS) rest.copy(alerts = emptyList(), summary = summary.copy(firingAlerts = null, criticalAlerts = 0)) else rest
}

/**
 * These items with the scheduler's message, or the scheduler that wrote none, the same pod had in [shown] (the snapshot, or the read
 * before) where they carry none yet: the pods' table lines have no message, which comes once the
 * pods are read whole. Its row keeps its words and its height in between. A replacement pod starts
 * with none; a pod that is not read whole again (past the pods read whole per poll, or its read
 * failed) keeps its own last message.
 */
internal fun List<AttentionItem>.withMessagesOf(shown: List<AttentionItem>?): List<AttentionItem> {
  val told = shown.orEmpty().filterIsInstance<AttentionItem.Unschedulable>().filter { it.message != null || it.unseen != null }.associateBy { it.said }
  if (told.isEmpty()) return this
  return map { item -> if (item is AttentionItem.Unschedulable && item.message == null && item.unseen == null) told[item.said]?.let { item.copy(message = it.message, unseen = it.unseen, asked = it.asked) } ?: item else item }
}

/** The workload and the pod the scheduler's message is read from. */
private val AttentionItem.Unschedulable.said
  get() = workload to pods.firstOrNull()?.metadata?.let { it.namespace to it.name }
