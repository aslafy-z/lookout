package casa.nerds.lookout.widget

import casa.nerds.lookout.integrations.Firing
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.AdmissionRead
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClusterWatch
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.JobHistory
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.ModuleTile
import casa.nerds.lookout.kube.ReplicaCount
import casa.nerds.lookout.kube.ScaleUpEvents
import casa.nerds.lookout.kube.TalosItems
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.NowTile
import java.time.Duration
import java.time.Instant

/** A list Now reads whatever the integrations, that a background read may miss. */
enum class CoreList {
  WARNINGS,
  CLAIMS,
  CRON_JOBS,
  WORKLOADS,
}

/**
 * What one background read of a cluster brought back for the widget: the lists Now reads, no
 * more. [pods] are the table lines with the troubled pods read whole ([Attention.troubled]),
 * [warnings] the warning events, [replicas] the workloads short of pods. An integration part is null when the integration is not found
 * or turned off for the cluster; [failed] are the integrations whose read failed, which keep
 * what the last snapshot said of them, as Now keeps a failed read's last value; so do the
 * core lists that failed, [unread], whose part here is empty. A list that was late counts as one
 * that failed.
 */
data class NowReads(
  val nodes: List<KubeNode>,
  val pods: List<KubePod>,
  val jobs: JobHistory,
  val warnings: List<KubeEvent>,
  val claims: List<AttentionItem>,
  val replicas: List<ReplicaCount> = emptyList(),
  /** The alerts firing. */
  val firing: Firing? = null,
  /** The tiles of the modules that were read. */
  val tiles: Map<IntegrationKind, ModuleTile> = emptyMap(),
  /** The admission checks and how their Services answer; null when the read failed, which keeps the last snapshot's webhooks. */
  val admission: AdmissionRead? = null,
  /** What each list Now watches told; one whose read failed is left out, which keeps what the last snapshot said of it. */
  val watches: Map<ClusterWatch, List<AttentionItem>> = emptyMap(),
  /** What each integration module told, of those in use whose read answered. */
  val modules: Map<IntegrationKind, List<AttentionItem>> = emptyMap(),
  val failed: Set<IntegrationKind> = emptySet(),
  val unread: Set<CoreList> = emptySet(),
  /** The tiles whose list the credentials may not read; their part above is empty and is not counted. */
  val refused: Set<NowTile> = emptySet(),
  /** The credentials may not read the nodes or every namespace; null when the access could not be read, which keeps what the last snapshot said of it. */
  val limited: Boolean? = false,
  /** The namespaces read whole in place of the cluster ([NowSummary.within]). */
  val within: List<String> = emptyList(),
) {
  /**
   * The snapshot Now would save from these lists, with the same derivations Now runs, at [now].
   * What a background read does not ask for (Talos, etcd, the volumes the kubelets measure, the
   * alerting rules, the last log line of a failing pod) is kept from [previous], with the time
   * the app read it, but for a machine that is not a node any more: the app reads it again when
   * it opens.
   */
  fun snapshot(previous: NowSnapshot?, now: Instant): NowSnapshot = kept(fresh(previous, now), previous)

  /** [fresh] with what [previous] said of the integrations that [failed]. */
  private fun kept(fresh: NowSnapshot, previous: NowSnapshot?): NowSnapshot {
    if (previous == null || failed.isEmpty()) return fresh
    val was = previous.summary
    var s = fresh
    if (IntegrationModules.alerting.any { m -> m.kinds.any { it in failed } }) s = s.copy(alerts = previous.alerts, summary = s.summary.copy(firingAlerts = was.firingAlerts, criticalAlerts = was.criticalAlerts))
    val unread = previous.modules.keys.plus(previous.tiles.keys).filterTo(HashSet()) { k -> IntegrationModules.of(k)?.kinds.orEmpty().any { it in failed } }
    s = s.copy(modules = s.modules + previous.modules.filterKeys { it in unread }, tiles = s.tiles + previous.tiles.filterKeys { it in unread })
    return s
  }

  /**
   * The items of the nodes, pods and workloads. A workload short of pods is told by its counts
   * and, for most kinds, by its last warning: with either unread, one [previous] told stays
   * unless its counts, when read, say it is whole, or an item of this read tells of it. So does
   * a failed Job, or a CronJob with failed runs, while the Jobs are unread.
   */
  private fun core(previous: NowSnapshot?, now: Instant): List<AttentionItem> {
    val cronJobs = if (CoreList.CRON_JOBS in unread) jobsByName() else jobs.cronJobs
    val counts = replicas + jobs.counts
    val items = Attention.items(pods, nodes, now, cronJobs, EventFold.lastPodWarnings(warnings), counts, EventFold.lastWorkloadWarnings(warnings), ScaleUpEvents.lastOfPods(warnings), jobs.over, jobs.failed)
    val short = previous?.core.orEmpty().filterIsInstance<AttentionItem.ShortWorkload>()
    val failed = if (CoreList.CRON_JOBS in unread) previous?.core.orEmpty().filter { it is AttentionItem.FailedJob || it is AttentionItem.FailingCronJob || it is AttentionItem.ShortWorkload && it.workload.kind == "Job" } else emptyList()
    val held =
      (failed + when {
        CoreList.WORKLOADS in unread -> short
        CoreList.WARNINGS in unread -> short.filter { s -> counts.any { it.workload == s.workload && it.wants } }
        else -> emptyList()
      }).distinct()
    val told = items.mapTo(HashSet()) { it.id.let { id -> Triple(id.kind, id.namespace, id.name) } }
    return items + held.filter { it.id.let { id -> Triple(id.kind, id.namespace, id.name) } !in told }
  }

  /** The CronJob of each Job of [pods] told by its name, which the controller makes of the CronJob's and the minute of the run: for when the Jobs were not read. */
  private fun jobsByName(): Map<Pair<String, String>, String> =
    pods.map { it.workload }.filter { it.kind == "Job" }.mapNotNull { job -> RUN_OF.matchEntire(job.name)?.let { (job.namespace to job.name) to it.groupValues[1] } }.toMap()

  private fun fresh(previous: NowSnapshot?, now: Instant): NowSnapshot {
    val core = core(previous, now)
    val webhooks = admission?.let { Admission.lasting(Admission.attention(it), previous?.webhooksSince.orEmpty(), previous?.webhooksAt, now.toEpochMilli()) }
    val machines = nodes.mapTo(HashSet()) { it.metadata.name }.takeUnless { NowTile.NODES in refused }
    fun held(items: List<AttentionItem>?) = items.orEmpty().let { if (machines == null) it else TalosItems.ofNodes(it, machines) }
    val summary =
      NowSummary(
        nodesReady = nodes.count { it.isReady }.takeUnless { NowTile.NODES in refused },
        nodes = nodes.size.takeUnless { NowTile.NODES in refused },
        warningsLastHour = if (CoreList.WARNINGS in unread) previous?.summary?.warningsLastHour else EventFold.warningsSince(warnings, now.minus(Duration.ofHours(1))).size.takeUnless { NowTile.WARNINGS in refused },
        firingAlerts = firing?.count,
        criticalAlerts = firing?.critical ?: 0,
        etcdMembers = previous?.summary?.etcdMembers,
        etcdNoLeader = previous?.summary?.etcdNoLeader ?: false,
        refused = refused,
        limited = limited ?: previous?.summary?.limited,
        within = if (limited == null) previous?.summary?.within.orEmpty() else within,
      )
        .withPods(pods, jobs.over)
    return NowSnapshot(
      core = core,
      firstFailureLog = null,
      summary = summary,
      savedAt = now.toEpochMilli(),
      claims = if (CoreList.CLAIMS in unread) previous?.claims.orEmpty() else Attention.warned(claims, EventFold.lastClaimWarnings(warnings)),
      talos = held(previous?.talos),
      etcd = previous?.etcd.orEmpty(),
      alerts = firing?.items.orEmpty(),
      fleet = held(previous?.fleet),
      modules = modules,
      tiles = tiles,
      volumes = held(previous?.volumes),
      webhooks = webhooks?.items ?: previous?.webhooks.orEmpty(),
      webhooksSince = webhooks?.since ?: previous?.webhooksSince.orEmpty(),
      webhooksAt = if (webhooks != null) now.toEpochMilli() else previous?.webhooksAt,
      watches = previous?.watches.orEmpty() + watches,
      alertRules = previous?.alertRules.orEmpty(),
      appReadAt = previous?.let { it.appReadAt ?: it.savedAt },
    )
  }

  private companion object {
    /** `backup-29771520`: a run of the CronJob `backup`, by the minutes since 1970 it was due at. */
    val RUN_OF = Regex("(.+)-[0-9]{8}")
  }
}
