package casa.nerds.lookout.widget

import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.Ceph
import casa.nerds.lookout.integrations.CephCluster
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.HelmRelease
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.Admission
import casa.nerds.lookout.kube.AdmissionRead
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EventFold
import casa.nerds.lookout.kube.JobHistory
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.ClusterAutoscaler
import casa.nerds.lookout.kube.Karpenter
import casa.nerds.lookout.kube.ReplicaCount
import casa.nerds.lookout.kube.ScaleUpEvents
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.store.NowSnapshot
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.NowTile
import casa.nerds.lookout.ui.integrations.Views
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
 * core lists that failed, [unread], whose part here is empty.
 */
data class NowReads(
  val nodes: List<KubeNode>,
  val pods: List<KubePod>,
  val jobs: JobHistory,
  val warnings: List<KubeEvent>,
  val claims: List<AttentionItem>,
  val replicas: List<ReplicaCount> = emptyList(),
  val alerts: List<AmAlert>? = null,
  val apps: List<ArgoApp>? = null,
  val ceph: List<CephCluster>? = null,
  val certificates: List<AttentionItem>? = null,
  val databases: List<AttentionItem>? = null,
  val vpas: List<AttentionItem>? = null,
  val flux: List<AttentionItem>? = null,
  val karpenter: Karpenter.Read? = null,
  val autoscaler: ClusterAutoscaler.Read? = null,
  val scrapes: List<AttentionItem>? = null,
  /** The integration [scrapes] was read under, whose failure keeps the last snapshot's. */
  val scrapeKind: IntegrationKind? = null,
  val helm: List<HelmRelease>? = null,
  /** The admission checks and how their Services answer; null when the read failed, which keeps the last snapshot's webhooks. */
  val admission: AdmissionRead? = null,
  val velero: List<AttentionItem>? = null,
  val kopiur: List<AttentionItem>? = null,
  /** What each integration module told, of those in use whose read answered. */
  val modules: Map<IntegrationKind, List<AttentionItem>> = emptyMap(),
  val failed: Set<IntegrationKind> = emptySet(),
  val unread: Set<CoreList> = emptySet(),
  /** The tiles whose list the credentials may not read; their part above is empty and is not counted. */
  val refused: Set<NowTile> = emptySet(),
  /** The credentials may not read the nodes or every namespace; null when the access could not be read. */
  val limited: Boolean? = false,
) {
  /**
   * The snapshot Now would save from these lists, with the same derivations Now runs, at [now].
   * What a background read does not ask for (Talos, etcd, the volumes the kubelets measure, the
   * alerting rules, the last log line of a failing pod) is kept from [previous]: the app reads
   * it again when it opens.
   */
  fun snapshot(previous: NowSnapshot?, now: Instant): NowSnapshot = kept(fresh(previous, now), previous)

  /** [fresh] with what [previous] said of the integrations that [failed]. */
  private fun kept(fresh: NowSnapshot, previous: NowSnapshot?): NowSnapshot {
    if (previous == null || failed.isEmpty()) return fresh
    val was = previous.summary
    var s = fresh
    if (IntegrationKind.ALERTMANAGER in failed) s = s.copy(alerts = previous.alerts, summary = s.summary.copy(firingAlerts = was.firingAlerts, criticalAlerts = was.criticalAlerts))
    if (IntegrationKind.ARGO_CD in failed) s = s.copy(gitOps = previous.gitOps, summary = s.summary.copy(appsSynced = was.appsSynced, apps = was.apps, appsWarn = was.appsWarn))
    if (IntegrationKind.ROOK_CEPH in failed) s = s.copy(storage = previous.storage, summary = s.summary.copy(cephHealth = was.cephHealth, cephFill = was.cephFill))
    if (IntegrationKind.CERT_MANAGER in failed) s = s.copy(certificates = previous.certificates)
    if (IntegrationKind.CLOUDNATIVE_PG in failed) s = s.copy(databases = previous.databases)
    if (IntegrationKind.VERTICAL_POD_AUTOSCALER in failed) s = s.copy(vpas = previous.vpas)
    if (IntegrationKind.FLUX in failed) s = s.copy(flux = previous.flux)
    if (IntegrationKind.VELERO in failed) s = s.copy(velero = previous.velero)
    if (IntegrationKind.KOPIUR in failed) s = s.copy(kopiur = previous.kopiur)
    s = s.copy(modules = s.modules + previous.modules.filterKeys { it in failed })
    if (IntegrationKind.KARPENTER in failed) s = s.copy(karpenter = previous.karpenter, summary = s.summary.copy(nodePoolsOk = was.nodePoolsOk, nodePools = was.nodePools))
    if (IntegrationKind.CLUSTER_AUTOSCALER in failed)
      s = s.copy(autoscaler = previous.autoscaler, summary = s.summary.copy(autoscalerState = was.autoscalerState, autoscalerGroups = was.autoscalerGroups, autoscalerGroupsOk = was.autoscalerGroupsOk))
    if (scrapeKind != null && scrapeKind in failed) s = s.copy(scrapes = previous.scrapes)
    if (IntegrationKind.HELM in failed) s = s.copy(helm = previous.helm, summary = s.summary.copy(helmDeployed = was.helmDeployed, helmReleases = was.helmReleases, helmWarn = was.helmWarn))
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
    val items = Attention.items(pods, nodes, now, cronJobs, EventFold.lastPodWarnings(warnings), replicas, EventFold.lastWorkloadWarnings(warnings), ScaleUpEvents.lastOfPods(warnings), jobs.over, jobs.failed)
    val short = previous?.core.orEmpty().filterIsInstance<AttentionItem.ShortWorkload>()
    val failed = if (CoreList.CRON_JOBS in unread) previous?.core.orEmpty().filter { it is AttentionItem.FailedJob || it is AttentionItem.FailingCronJob } else emptyList()
    val held =
      failed + when {
        CoreList.WORKLOADS in unread -> short
        CoreList.WARNINGS in unread -> short.filter { s -> replicas.any { it.workload == s.workload && it.wants } }
        else -> emptyList()
      }
    val told = items.mapTo(HashSet()) { it.id.let { id -> Triple(id.kind, id.namespace, id.name) } }
    return items + held.filter { it.id.let { id -> Triple(id.kind, id.namespace, id.name) } !in told }
  }

  /** The CronJob of each Job of [pods] told by its name, which the controller makes of the CronJob's and the minute of the run: for when the Jobs were not read. */
  private fun jobsByName(): Map<Pair<String, String>, String> =
    pods.map { it.workload }.filter { it.kind == "Job" }.mapNotNull { job -> RUN_OF.matchEntire(job.name)?.let { (job.namespace to job.name) to it.groupValues[1] } }.toMap()

  private fun fresh(previous: NowSnapshot?, now: Instant): NowSnapshot {
    val core = core(previous, now)
    val argo = apps?.let { Views.apps(it) }
    val gitOps = apps?.let { Attention.argo(it, now) }.orEmpty()
    val cephLine = ceph?.let { Views.ceph(it) }
    val helmItems = helm?.let { Helm.attention(it, now) }.orEmpty()
    val webhooks = admission?.let { Admission.lasting(Admission.attention(it), previous?.webhooksSince.orEmpty(), previous?.webhooksAt, now.toEpochMilli()) }
    val summary =
      NowSummary(
        nodesReady = nodes.count { it.isReady }.takeUnless { NowTile.NODES in refused },
        nodes = nodes.size.takeUnless { NowTile.NODES in refused },
        warningsLastHour = if (CoreList.WARNINGS in unread) previous?.summary?.warningsLastHour else EventFold.warningsSince(warnings, now.minus(Duration.ofHours(1))).size.takeUnless { NowTile.WARNINGS in refused },
        firingAlerts = alerts?.count { it.counted },
        criticalAlerts = alerts.orEmpty().count { it.critical },
        appsSynced = argo?.synced,
        apps = argo?.total,
        appsWarn = argo != null && gitOps.isNotEmpty(),
        cephHealth = cephLine?.health,
        cephFill = cephLine?.fill,
        etcdMembers = previous?.summary?.etcdMembers,
        etcdNoLeader = previous?.summary?.etcdNoLeader ?: false,
        helmDeployed = helm?.count { it.latest.status == Helm.DEPLOYED },
        helmReleases = helm?.size,
        helmWarn = helmItems.isNotEmpty(),
        nodePoolsOk = karpenter?.poolsOk,
        nodePools = karpenter?.pools,
        autoscalerState = autoscaler?.state,
        autoscalerGroups = autoscaler?.groups,
        autoscalerGroupsOk = autoscaler?.groupsOk,
        refused = refused,
        limited = limited,
      )
        .withPods(pods, jobs.over)
    return NowSnapshot(
      core = core,
      gitOps = gitOps,
      storage = ceph?.let { Ceph.attention(it) }.orEmpty(),
      firstFailureLog = null,
      summary = summary,
      savedAt = now.toEpochMilli(),
      certificates = certificates.orEmpty(),
      databases = databases.orEmpty(),
      claims = if (CoreList.CLAIMS in unread) previous?.claims.orEmpty() else claims,
      flux = flux.orEmpty(),
      talos = previous?.talos.orEmpty(),
      etcd = previous?.etcd.orEmpty(),
      alerts = alerts?.let { Attention.alerts(it) }.orEmpty(),
      fleet = previous?.fleet.orEmpty(),
      helm = helmItems,
      velero = velero.orEmpty(),
      kopiur = kopiur.orEmpty(),
      modules = modules,
      karpenter = karpenter?.items.orEmpty(),
      autoscaler = autoscaler?.items.orEmpty(),
      vpas = vpas.orEmpty(),
      scrapes = scrapes.orEmpty(),
      volumes = previous?.volumes.orEmpty(),
      webhooks = webhooks?.items ?: previous?.webhooks.orEmpty(),
      webhooksSince = webhooks?.since ?: previous?.webhooksSince.orEmpty(),
      webhooksAt = if (webhooks != null) now.toEpochMilli() else previous?.webhooksAt,
      alertRules = previous?.alertRules.orEmpty(),
    )
  }

  private companion object {
    /** `backup-29771520`: a run of the CronJob `backup`, by the minutes since 1970 it was due at. */
    val RUN_OF = Regex("(.+)-[0-9]{8}")
  }
}
