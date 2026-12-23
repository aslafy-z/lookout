package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoAppState
import casa.nerds.lookout.integrations.ArgoOpStage
import casa.nerds.lookout.integrations.ArgoProgress
import casa.nerds.lookout.integrations.RuleGroup
import casa.nerds.lookout.talos.TalosEtcdMember
import java.time.Duration
import java.time.Instant
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.CrossplaneLists
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.txt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Something on the cluster that needs a person, most urgent first. */
@Serializable
sealed interface AttentionItem {
  val severity: Severity

  /** Pods of one workload whose containers fail to start or keep crashing; [removal] is a node of theirs a node autoscaler is taking away. */
  @Serializable
  data class FailingWorkload(val workload: WorkloadRef, val reason: String, val restarts: Int, val pods: List<KubePod>, val removal: NodeRemoval? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.FAIL
  }

  /** A Job no CronJob started that failed and left no pod to tell of it, and when it was made: its line does not say when it failed. */
  @Serializable
  data class FailedJob(val namespace: String, val name: String, val started: String?) : AttentionItem {
    override val severity: Severity
      get() = Severity.FAIL
  }

  /**
   * A CronJob with runs (its Jobs) that failed or whose pods did, and when the last of them did:
   * for a run without a pod left, when it began.
   */
  @Serializable
  data class FailingCronJob(val namespace: String, val name: String, val failedRuns: Int, val reason: String, val lastFailure: String?) : AttentionItem {
    override val severity: Severity
      get() = Severity.FAIL
  }

  /**
   * Pods of one workload that the scheduler cannot place. [scaleUp] is what a node autoscaler
   * said last about one of them (`NotTriggerScaleUp: ...`), as [ScaleUpEvents.lastOfPods] keeps it.
   */
  @Serializable
  data class Unschedulable(val workload: WorkloadRef, val message: String?, val pods: List<KubePod>, val scaleUp: String? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A node whose kubelet is not ready; [talosServices] are the Talos services of that machine that are not healthy. */
  @Serializable
  data class NodeNotReady(val node: KubeNode, val talosServices: List<String> = emptyList()) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A node whose kubelet reports it short of memory, disk or process ids: [conditions] are the ones that are true. */
  @Serializable
  data class NodePressure(val node: String, val conditions: List<String>) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A node closed to new pods [since] longer than [Attention.CORDON_GRACE]: maintenance that may have been forgotten. */
  @Serializable
  data class NodeCordoned(val node: String, val since: String) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** Pods of one workload asked to go that are still there; [since] is when the first of them was asked to go. */
  @Serializable
  data class StuckDeletion(val workload: WorkloadRef, val pods: List<String>, val since: String, val removal: NodeRemoval? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * Pods of one workload placed on a node [since] longer than [Attention.STARTING_GRACE] ago whose
   * containers have not started: [reason] is where they wait ("ContainerCreating", "Init:0/2"),
   * [warning] the last warning event about one of them ("FailedAttachVolume: …"), if any.
   */
  @Serializable
  data class StuckStarting(val workload: WorkloadRef, val reason: String, val pods: List<String>, val since: String, val warning: String? = null, val removal: NodeRemoval? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * Pods of one workload running but not ready [since] longer than [Attention.NOT_READY_GRACE]:
   * they take no traffic. [warning] is the last warning event about one of them, when there is
   * one ("Unhealthy: Readiness probe failed: …").
   */
  @Serializable
  data class NotReadyWorkload(val workload: WorkloadRef, val pods: List<String>, val since: String, val warning: String? = null, val removal: NodeRemoval? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * A Deployment, StatefulSet or DaemonSet with [available] of the [desired] pods it wants and
   * none of its pods in trouble to tell why: [cause] is what the cluster says keeps it short
   * (a quota exceeded, an admission webhook that denies, a missing ServiceAccount, a rollout
   * past its deadline), [since] when it began to say so. None available is broken.
   * [updated] is set when enough are available, of an older template: how many are of the last one.
   */
  @Serializable
  data class ShortWorkload(val workload: WorkloadRef, val available: Int, val desired: Int, val cause: String, val since: String, val updated: Int? = null) : AttentionItem {
    override val severity: Severity
      get() = if (available == 0) Severity.FAIL else Severity.WARN
  }

  /**
   * A PersistentVolumeClaim Pending [since] longer than [Attention.CLAIM_GRACE] with nothing left
   * to wait for. [storageClass] is the class it asks for, null for none; [classMissing] says the
   * cluster has no such class.
   */
  @Serializable
  data class PendingClaim(val namespace: String, val name: String, val since: String, val storageClass: String?, val classMissing: Boolean) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * A claim whose volume is [percent] full, and [inodePercent] of its inodes where the
   * filesystem counts them, as the kubelet measures it ([usedBytes] of [capacityBytes]), mounted
   * by [pods]. From [Attention.VOLUME_WARN] it needs a look; from [Attention.VOLUME_FULL], of its
   * bytes or of its inodes, writes are about to fail.
   */
  @Serializable
  data class VolumeFilling(val namespace: String, val name: String, val percent: Int, val inodePercent: Int?, val usedBytes: Long, val capacityBytes: Long, val pods: List<String>) : AttentionItem {
    override val severity: Severity
      get() = if (percent >= Attention.VOLUME_FULL || (inodePercent ?: 0) >= Attention.VOLUME_FULL) Severity.FAIL else Severity.WARN
  }

  /**
   * A critical alert firing, neither silenced nor inhibited: every instance of one alert name
   * that is not told on the item of the object it names.
   */
  @Serializable
  data class Alert(val name: String, val instances: List<AlertInstance>) : AttentionItem {
    override val severity: Severity
      get() = Severity.FAIL
  }

  /**
   * Alerting rules the rule [engine] (vmalert or Prometheus) cannot evaluate: [failing] of [total]
   * with the first [error]. With [total] 0 the engine itself did not answer, and [error] says how.
   * Either way an alert count of zero does not mean nothing is wrong.
   */
  @Serializable
  data class AlertRules(val engine: String, val failing: Int, val total: Int, val error: String?) : AttentionItem {
    /** No rule is evaluated: every alert is silent. */
    val blind: Boolean
      get() = total == 0 || failing == total

    override val severity: Severity
      get() = if (blind) Severity.FAIL else Severity.WARN
  }

  /** A Talos machine with [services] that are not healthy; [node] is where the Talos API reaches it. */
  @Serializable
  data class TalosServices(val machine: String, val node: String?, val services: List<String>) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A Talos machine whose clock is not in sync, [since] when it tells; [node] is where the Talos API reaches it. */
  @Serializable
  data class TalosTime(val machine: String, val node: String?, val since: String?) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A Talos machine out of the running stage [since] longer than a boot or an upgrade takes: [stage] is where it stands. */
  @Serializable
  data class TalosStage(val machine: String, val node: String?, val stage: String, val since: String) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** Talos machines on different [versions] while nothing is being upgraded; [counts] are how many run each. */
  @Serializable
  data class TalosDrift(val versions: List<String>, val counts: List<Int>) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * etcd raising [alarms], or with so few of its [voters] that one more failure stops writes
   * where [controlPlanes] machines could hold more. [node] is the control plane it was asked of.
   */
  @Serializable
  data class Etcd(val node: String?, val alarms: List<String>, val voters: Int, val controlPlanes: Int) : AttentionItem {
    override val severity: Severity
      get() = if (alarms.isNotEmpty()) Severity.FAIL else Severity.WARN
  }

  /** A Flux Kustomization, HelmRelease or source ([kind]) whose reconciliation failed, or that has stayed suspended. */
  @Serializable
  data class Flux(val kind: String, val namespace: String, val name: String, val message: Txt, val failing: Boolean) : AttentionItem {
    override val severity: Severity
      get() = if (failing) Severity.FAIL else Severity.WARN
  }

  /**
   * What of Velero needs a person ([trouble], one of [VeleroTrouble]): a schedule whose backups
   * failed in the last day or that is late, a backup made by hand that failed, a storage location
   * Velero cannot reach, a restore that failed or does not end. [kind] and [name] are the object
   * the item opens: for the failed backups of a schedule, the schedule, which lists them.
   */
  @Serializable
  data class Velero(val kind: String, val namespace: String, val name: String, val message: Txt, val failing: Boolean, val trouble: String) : AttentionItem {
    override val severity: Severity
      get() = if (failing) Severity.FAIL else Severity.WARN
  }

  /**
   * A Crossplane composite of any kind that is not synced, not ready or paused for long, or a
   * package (a provider, a function) that is not healthy, in the trouble [Reason] names.
   */
  @Serializable
  data class Crossplane(val kind: String, val group: String, val namespace: String, val name: String, val message: Txt, val failing: Boolean, val trouble: String) : AttentionItem {
    override val severity: Severity
      get() = if (failing) Severity.FAIL else Severity.WARN
  }

  /**
   * What of Kopiur needs a person ([trouble], one of [KopiurTrouble]): a schedule whose
   * snapshots failed in the last day, that Kopiur stalled or that is late, a snapshot that waits
   * on something it names, a repository it cannot use, a restore that failed or does not end, a
   * maintenance that keeps failing. [kind] and [name] are the object the item opens: for the
   * failed snapshots of a schedule, the schedule, which lists them.
   */
  @Serializable
  data class Kopiur(val kind: String, val namespace: String, val name: String, val message: Txt, val failing: Boolean, val trouble: String) : AttentionItem {
    override val severity: Severity
      get() = if (failing) Severity.FAIL else Severity.WARN
  }

  /**
   * A Helm release whose latest [revision] failed, or has been in a pending [status] [since]
   * longer than [casa.nerds.lookout.integrations.Helm.PENDING_GRACE]: Helm was interrupted.
   */
  @Serializable
  data class HelmRelease(val namespace: String, val name: String, val status: String, val revision: Int, val since: String?) : AttentionItem {
    override val severity: Severity
      get() = if (since == null) Severity.FAIL else Severity.WARN
  }

  /**
   * An Argo CD application that is degraded, missing or out of sync, whose health Argo CD cannot
   * tell, or that it reports an error on: [condition] is the type of its first error condition
   * (ComparisonError, SyncError, InvalidSpecError...) and [message] what that one says.
   * [progressingSince] is set for an app Progressing longer than [Attention.PROGRESSING_GRACE],
   * [syncingSince] for one whose sync has run longer than that.
   */
  @Serializable
  data class GitOpsApp(
    val name: String,
    val namespace: String,
    val sync: String,
    val health: String,
    val condition: String? = null,
    val message: String? = null,
    val progressingSince: String? = null,
    val syncingSince: String? = null,
  ) : AttentionItem {
    /** It does not run as its source says. */
    val failing: Boolean
      get() = health == "Degraded" || health == "Missing"

    override val severity: Severity
      get() = if (failing) Severity.FAIL else Severity.WARN
  }

  /**
   * An Argo CD application with something under way that needs no person yet: an operation
   * asked, running or terminating ([stage]), how far it is ([synced] of [total], the hooks of
   * [step] or the [wave]), or, with no [stage], the app Progressing once its sync is done.
   * [since] is when it started, null when the app does not say.
   */
  @Serializable
  data class ArgoUnderWay(
    val name: String,
    val namespace: String,
    val stage: ArgoOpStage? = null,
    val synced: Int = 0,
    val total: Int = 0,
    val step: String? = null,
    val wave: Long? = null,
    val since: String? = null,
  ) : AttentionItem {
    override val severity: Severity
      get() = Severity.UNDER_WAY
  }

  /**
   * A Ceph cluster that does not report HEALTH_OK, with the check that threatens the most, or
   * whose health nobody has checked [uncheckedSince]: [health] is then what it was.
   */
  @Serializable
  data class Storage(val health: String, val message: String?, val namespace: String = "", val name: String = "", val uncheckedSince: String? = null) : AttentionItem {
    /** What the item goes by: the health, unless it was fine when last checked. */
    val title: Txt
      get() = if (uncheckedSince != null && health == "HEALTH_OK") txt(R.string.now_ceph_unchecked_title) else txt(R.string.now_ceph_title, health)

    override val severity: Severity
      get() = if (health == "HEALTH_ERR") Severity.FAIL else Severity.WARN
  }

  /** A cert-manager Certificate that is not Ready, expired, or close to its end and not renewed. */
  @Serializable
  data class Certificate(val namespace: String, val name: String, val message: Txt, val failing: Boolean) : AttentionItem {
    override val severity: Severity
      get() = if (failing) Severity.FAIL else Severity.WARN
  }

  /**
   * The client certificate of the kubeconfig Lookout reads the cluster with, in its last days
   * or [ended]: once over, the API server refuses it.
   */
  @Serializable
  data class KubeconfigCertificate(val expires: Long, val ended: Boolean) : AttentionItem {
    override val severity: Severity
      get() = if (ended) Severity.FAIL else Severity.WARN
  }

  /** A CloudNativePG cluster without a primary, or with instances that are not ready. */
  @Serializable
  data class Database(val namespace: String, val name: String, val message: Txt, val failing: Boolean) : AttentionItem {
    override val severity: Severity
      get() = if (failing) Severity.FAIL else Severity.WARN
  }

  /**
   * A Karpenter NodePool that launches no node while [pending] pods wait for one: at its
   * [limits] (`cpu 100/100`), or [blocked] (its NodeClass not ready, its spec not valid).
   */
  @Serializable
  data class NodePool(val name: String, val limits: List<String>, val blocked: Txt?, val pending: Int = 0) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * A Karpenter NodeClaim stuck before it is ready, at [stage]: Launched (the cloud refused the
   * instance), Registered (its node does not join), Initialized (its node does not finish
   * starting), [since] when, with what Karpenter says.
   */
  @Serializable
  data class NodeClaim(val name: String, val nodePool: String?, val stage: String, val message: String?, val since: String?) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * Cluster Autoscaler of [namespace] in trouble: [state] Unhealthy (too many nodes not ready, it
   * stops scaling; [detail] counts them), or Silent (its status not written [since] a while: it
   * does not run).
   */
  @Serializable
  data class ClusterAutoscaler(val namespace: String, val state: String, val detail: String?, val since: String?) : AttentionItem {
    override val severity: Severity
      get() = if (state == "Silent") Severity.FAIL else Severity.WARN
  }

  /** A node group Cluster Autoscaler backs off from after a failed scale-up, with the cloud's error. */
  @Serializable
  data class NodeGroupBackoff(val namespace: String, val group: String, val code: String?, val message: String?) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * A container of a workload killed for memory within [Vpas.OOM_WINDOW] whose memory limit
   * ([limit] true) or else request, [below], is under the [target] of the VerticalPodAutoscaler
   * [vpa] that sizes the workload ([kind] [workload]): the VPA asks for more than it got.
   * [killedAt] is when it was killed last.
   */
  @Serializable
  data class OomBelowTarget(
    val namespace: String,
    val kind: String,
    val workload: String,
    val container: String,
    val vpa: String,
    val target: String,
    val below: String,
    val limit: Boolean,
    val killedAt: String,
  ) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * A ServiceMonitor, PodMonitor, Probe, ScrapeConfig or VM scrape of [group] with targets down
   * (all of them when [failing]), or whose selector picks nothing ([empty]). [subjects] are the
   * Services and Pods its down targets scrape, which an alert about them is folded into.
   */
  @Serializable
  data class Scrape(val kind: String, val group: String, val namespace: String, val name: String, val message: Txt, val failing: Boolean, val empty: Boolean, val subjects: List<Subject> = emptyList()) : AttentionItem {
    override val severity: Severity
      get() = if (failing) Severity.FAIL else Severity.WARN
  }

  /**
   * An admission webhook configuration ([kind] Mutating or ValidatingWebhookConfiguration, named
   * [name]) whose [webhooks] call Services that have no ready endpoint. When one of them fails
   * closed ([failClosed]) the writes it catches are turned down, a rollout of what it checks
   * stalls: [services] are the Services of those, and [skipped] the Services of the ones down
   * that fail open. Otherwise [services] are those of the ones down, whose writes go through
   * unchecked, and [skipped] is empty.
   */
  @Serializable
  data class Webhook(val kind: String, val name: String, val webhooks: List<String>, val services: List<String>, val failClosed: Boolean, val skipped: List<String> = emptyList()) : AttentionItem {
    override val severity: Severity
      get() = if (failClosed) Severity.FAIL else Severity.WARN
  }
}

/** A node a node autoscaler is taking away ([by]: Karpenter, Cluster Autoscaler), told on the items of the pods it holds. */
@Serializable data class NodeRemoval(val node: String, val by: String)

/** One firing instance of an alert: the fingerprint its page goes by, what it says, the object it names, and the host of the [machine] it measured. */
@Serializable data class AlertInstance(val fingerprint: String, val summary: String? = null, val target: Subject? = null, val machine: String? = null)

/** An object as an alert or an item names it; [namespace] is empty for a cluster-wide one. */
@Serializable data class Subject(val kind: String, val namespace: String, val name: String)

/** Items with the alerts about their objects taken in: [alerts] names them by [ItemId.key]. */
data class Folded(val items: List<AttentionItem>, val alerts: Map<String, List<String>>)

enum class Severity {
  FAIL,
  WARN,

  /** Under way and as expected: listed after every trouble, with a blue ring, and counted in no headline. */
  UNDER_WAY,
}

object Attention {

  /** Pods pending for less than this are still normal start-up, not a problem. */
  val PENDING_GRACE: Duration = Duration.ofMinutes(2)

  /** A node cordoned for less than this is maintenance under way. */
  val CORDON_GRACE: Duration = Duration.ofHours(1)

  /** A pod gone within this of the end of its grace period is a slow stop, not a stuck one. */
  val DELETION_GRACE: Duration = Duration.ofMinutes(10)

  /** Volumes attached and images pulled within this is a slow start; past it, something is in the way. */
  val STARTING_GRACE: Duration = Duration.ofMinutes(10)

  /** A pod not ready for less than this is starting, rolling or blipping. */
  val NOT_READY_GRACE: Duration = Duration.ofMinutes(10)

  /** A workload short of pods for less than this is retrying, as its controller does on a failure. */
  val SHORT_GRACE: Duration = Duration.ofMinutes(5)

  /** A warning about a workload last seen longer ago than this says nothing of it now. */
  val WARNING_STALE: Duration = Duration.ofMinutes(30)

  /** A claim is provisioned within this, or something is wrong. */
  val CLAIM_GRACE: Duration = Duration.ofMinutes(5)

  /** A volume this full, in percent of its bytes, needs a look. */
  const val VOLUME_WARN = 85

  /** A volume this full, in percent of its bytes or of its inodes, is about to refuse writes. */
  const val VOLUME_FULL = 95

  /** A rollout or a sync that waits on its resources ends within this, or something holds it. */
  val PROGRESSING_GRACE: Duration = Duration.ofMinutes(30)

  /** Argo CD assesses a new app within this: until then its health is not known yet. */
  val NEW_APP_GRACE: Duration = Duration.ofMinutes(2)

  /** The alert labels that name an object an item can be about, with its kind. */
  private val ALERT_KINDS =
    mapOf("persistentvolumeclaim" to "PersistentVolumeClaim", "deployment" to "Deployment", "statefulset" to "StatefulSet", "daemonset" to "DaemonSet", "pod" to "Pod", "node" to "Node", "service" to "Service")

  private const val WAIT_FOR_CONSUMER = "WaitForFirstConsumer"

  /** Set by the scheduler on a claim once a pod that mounts it has a node. */
  private const val SELECTED_NODE = "volume.kubernetes.io/selected-node"

  /**
   * [cronJobs] names the CronJob of each Job it started, by the Job's namespace and name: the
   * failing pods of those Jobs count as failed runs of their CronJob. [warnings] holds the last
   * warning event of each pod, by its namespace and name, told on a pod that does not start.
   * [replicas] and [workloadWarnings] find the workloads short of pods ([shortWorkloads]).
   * [jobsOver] are the Jobs whose failed pods are no trouble any more ([JobHistory.over]), and
   * [failedJobs] the ones that failed ([JobHistory.failed]), told where no pod of theirs is.
   * [scaleUps] holds what a node autoscaler said last about each pod ([ScaleUpEvents.lastOfPods]),
   * told on a pod the scheduler cannot place. A pod in trouble on a node a node autoscaler is
   * taking away ([NodeRemovals]) says so on its item.
   */
  fun items(
    pods: List<KubePod>,
    nodes: List<KubeNode>,
    now: Instant,
    cronJobs: Map<Pair<String, String>, String> = emptyMap(),
    warnings: Map<Pair<String, String>, String> = emptyMap(),
    replicas: List<ReplicaCount> = emptyList(),
    workloadWarnings: Map<WorkloadRef, WorkloadWarning> = emptyMap(),
    scaleUps: Map<Pair<String, String>, String> = emptyMap(),
    jobsOver: Set<Pair<String, String>> = emptySet(),
    failedJobs: List<JobRun> = emptyList(),
  ): List<AttentionItem> {
    fun cronJobOf(w: WorkloadRef) = if (w.kind == "Job") cronJobs[w.namespace to w.name] else null
    val removing = NodeRemovals.of(nodes)
    val removalOf: (List<KubePod>) -> NodeRemoval? = { group -> if (removing.isEmpty()) null else group.firstNotNullOfOrNull { p -> p.spec.nodeName?.let { removing[it] } } }
    val (runs, others) = pods.filter { it.problem != null && !ofJobOver(it, jobsOver) }.groupBy { it.workload }.entries.partition { cronJobOf(it.key) != null }
    val failing =
      others
        .map { (workload, group) ->
          AttentionItem.FailingWorkload(workload, group.first().problem!!, group.sumOf { it.restarts }, group.sortedByDescending { it.restarts }, removalOf(group))
        }
        .sortedByDescending { it.restarts }
    val told = (runs + others).mapTo(HashSet()) { it.key }
    val (runsAlone, jobsAlone) = failedJobs.filter { WorkloadRef("Job", it.namespace, it.name) !in told }.partition { it.cronJob != null }
    val failedJobItems = jobsAlone.sortedWith(compareBy({ it.namespace }, { it.name })).map { AttentionItem.FailedJob(it.namespace, it.name, it.created?.toString()) }
    val byPods = runs.groupBy { (job, _) -> job.namespace to cronJobOf(job)!! }
    val byRun = runsAlone.groupBy { it.namespace to it.cronJob!! }
    val failingCronJobs =
      (byPods.keys + byRun.keys)
        .map { cronJob ->
          val jobs = byPods[cronJob].orEmpty()
          val alone = byRun[cronJob].orEmpty()
          val (reason, at) = (jobs.flatMap { it.value }.map { it.problem!! to failedAt(it) } + alone.map { Jobs.FAILED to it.created }).maxBy { it.second ?: Instant.MIN }
          AttentionItem.FailingCronJob(cronJob.first, cronJob.second, jobs.size + alone.size, reason, at?.toString())
        }
        .sortedWith(compareBy({ it.namespace }, { it.name }))
    val unschedulable =
      pods
        .filter { it.isUnschedulable && (it.startedAt?.let { s -> Duration.between(s, now) > PENDING_GRACE } ?: true) }
        .groupBy { it.workload }
        .map { (workload, group) -> AttentionItem.Unschedulable(workload, group.first().unschedulableMessage, group, group.firstNotNullOfOrNull { scaleUps[it.metadata.namespace.orEmpty() to it.metadata.name] }) }
        .sortedBy { it.workload.name }
    val notReady = nodes.filterNot { it.isReady }.sortedBy { it.metadata.name }.map { AttentionItem.NodeNotReady(it) }
    val pressure = nodes.filter { it.pressures.isNotEmpty() }.sortedBy { it.metadata.name }.map { AttentionItem.NodePressure(it.metadata.name, it.pressures.sorted()) }
    // A long cordon is a reminder: a node already listed for something worse is not listed twice.
    val cordoned =
      nodes
        .filter { it.isReady && it.pressures.isEmpty() }
        .mapNotNull { n -> n.cordonedSince?.takeIf { Duration.between(it, now) > CORDON_GRACE }?.let { AttentionItem.NodeCordoned(n.metadata.name, it.toString()) } }
        .sortedBy { it.node }
    return failing + failedJobItems + failingCronJobs + notReady + pressure + unschedulable + shortWorkloads(replicas, pods, workloadWarnings, now) + stuckStarting(pods, now, warnings, removalOf) + notReady(pods, now, warnings, removalOf) + stuckDeletions(pods, now, removalOf) + cordoned
  }

  /**
   * The workloads of [counts] short of available pods, or of pods of their last template, while none of their [pods] is in trouble
   * (failing, waiting, not ready, asked to go): such a pod has an item of its own, now or past
   * its grace, that tells why. One item per workload, the broken first, then the oldest. What
   * keeps it short must be said: a Deployment says it in its conditions, its ReplicaSet failing
   * to create pods (ReplicaFailure) for over [SHORT_GRACE] or its rollout past its deadline
   * (ProgressDeadlineExceeded, a grace of its own); a StatefulSet, a DaemonSet or a ReplicaSet
   * of its own in its last warning event ([warnings]), begun over [SHORT_GRACE] ago and seen within [WARNING_STALE].
   * Short with nothing said is a rollout or a scale-up under way, and is not listed.
   */
  fun shortWorkloads(counts: List<ReplicaCount>, pods: List<KubePod>, warnings: Map<WorkloadRef, WorkloadWarning>, now: Instant): List<AttentionItem> {
    if (counts.none { it.wants }) return emptyList()
    val blamed = blamed(pods)
    return counts
      .filter { it.wants && it.workload !in blamed }
      .mapNotNull { c -> shortfall(c, warnings[c.workload], now)?.let { (cause, since) -> AttentionItem.ShortWorkload(c.workload, c.available, c.desired, cause, since.toString(), c.updated.takeIf { !c.short }) } }
      .sortedWith(compareBy({ it.severity }, { it.since }))
  }

  /** The workloads whose [pods] tell by themselves why they are short. */
  fun blamed(pods: List<KubePod>): Set<WorkloadRef> = pods.filter(::inTrouble).mapTo(HashSet()) { it.workload }

  /** What keeps [count] short and since when, as [shortWorkloads] reads it; null when nothing does yet. */
  private fun shortfall(count: ReplicaCount, warning: WorkloadWarning?, now: Instant): Pair<String, Instant>? {
    val limit = now.minus(SHORT_GRACE)
    if (count.workload.kind == "Deployment") {
      fun at(c: WorkloadCondition?) = c?.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
      fun said(c: WorkloadCondition) = Replicas.cause(c.message?.takeIf { it.isNotBlank() } ?: c.reason.orEmpty())
      val failure = count.conditions.firstOrNull { it.type == "ReplicaFailure" && it.status == "True" }?.takeIf { at(it)?.let { t -> t < limit } == true }
      val deadline = count.conditions.firstOrNull { it.type == "Progressing" && it.status == "False" && it.reason == "ProgressDeadlineExceeded" }?.takeIf { at(it) != null }
      val cause = failure ?: deadline ?: return null
      return said(cause) to listOfNotNull(at(failure), at(deadline)).min()
    }
    val w = warning ?: return null
    val first = w.firstSeen ?: w.lastSeen ?: return null
    if (first >= limit || (w.lastSeen ?: first) < now.minus(WARNING_STALE)) return null
    return Replicas.cause(w.message) to first
  }

  /** A pod whose own item tells, now or past its grace, why its workload is short. */
  private fun inTrouble(pod: KubePod): Boolean =
    pod.metadata.deletionTimestamp != null ||
      pod.problem != null ||
      pod.status.phase == "Pending" ||
      (pod.status.phase == "Running" && pod.status.containerStatuses.any { !it.ready })

  /** The running pods not ready past [NOT_READY_GRACE], by workload, the longest first. */
  private fun notReady(pods: List<KubePod>, now: Instant, warnings: Map<Pair<String, String>, String>, removalOf: (List<KubePod>) -> NodeRemoval?): List<AttentionItem> {
    val limit = now.minus(NOT_READY_GRACE)
    return pods
      .mapNotNull { p -> p.notReadySince?.takeIf { it < limit }?.let { p to it } }
      .groupBy { it.first.workload }
      .map { (workload, group) ->
        val sorted = group.sortedBy { it.second }
        val warning = sorted.firstNotNullOfOrNull { (p, _) -> warnings[p.metadata.namespace.orEmpty() to p.metadata.name] }
        AttentionItem.NotReadyWorkload(workload, sorted.map { it.first.metadata.name }, sorted.first().second.toString(), warning, removalOf(sorted.map { it.first }))
      }
      .sortedBy { it.since }
  }

  /** The pods on a node past [STARTING_GRACE] that have not started, by workload, the longest waiting first. */
  private fun stuckStarting(pods: List<KubePod>, now: Instant, warnings: Map<Pair<String, String>, String>, removalOf: (List<KubePod>) -> NodeRemoval?): List<AttentionItem> {
    val limit = now.minus(STARTING_GRACE)
    return pods
      .mapNotNull { p -> p.starting?.let { reason -> p.startedAt?.takeIf { it < limit }?.let { Triple(p, reason, it) } } }
      .groupBy { it.first.workload }
      .map { (workload, stuck) ->
        val sorted = stuck.sortedBy { it.third }
        val warning = sorted.firstNotNullOfOrNull { (p, _, _) -> warnings[p.metadata.namespace.orEmpty() to p.metadata.name] }
        AttentionItem.StuckStarting(workload, sorted.first().second, sorted.map { it.first.metadata.name }, sorted.first().third.toString(), warning, removalOf(sorted.map { it.first }))
      }
      .sortedBy { it.since }
  }

  /** The pods stuck terminating ([PodDeletion.stuck]), by workload, the longest terminating first. */
  private fun stuckDeletions(pods: List<KubePod>, now: Instant, removalOf: (List<KubePod>) -> NodeRemoval?): List<AttentionItem> {
    return pods
      .mapNotNull { p -> PodDeletion.asked(p)?.takeIf { PodDeletion.stuck(p, now) }?.let { p to it } }
      .groupBy { it.first.workload }
      .map { (workload, stuck) -> AttentionItem.StuckDeletion(workload, stuck.sortedBy { it.second }.map { it.first.metadata.name }, stuck.minOf { it.second }.toString(), removalOf(stuck.map { it.first })) }
      .sortedBy { it.since }
  }

  /**
   * The claims of [claims] Pending for over [CLAIM_GRACE] that nothing will bind as things are,
   * the oldest first. A claim of a class that binds at the first consumer is waiting as planned
   * until a pod that mounts it is scheduled (the scheduler then names the node on the claim).
   * With [classes] null (they could not be read) only such a claim with its node named is listed.
   */
  fun claims(claims: List<Claim>, classes: List<StorageClass>?, now: Instant): List<AttentionItem> {
    val limit = now.minus(CLAIM_GRACE)
    val byName = classes?.associateBy { it.metadata.name }
    return claims
      .mapNotNull { c ->
        if (c.status.phase != "Pending") return@mapNotNull null
        val created = c.metadata.creationTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }?.takeIf { it < limit } ?: return@mapNotNull null
        val name = c.spec.storageClassName?.takeIf { it.isNotEmpty() }
        val nodeChosen = SELECTED_NODE in c.metadata.annotations
        val storageClass = name?.let { byName?.get(it) }
        val listed =
          when {
            nodeChosen || name == null -> true
            byName == null -> false
            storageClass == null -> true
            else -> storageClass.volumeBindingMode != WAIT_FOR_CONSUMER
          }
        if (!listed) return@mapNotNull null
        created to AttentionItem.PendingClaim(c.metadata.namespace, c.metadata.name, created.toString(), name, classMissing = name != null && byName != null && storageClass == null)
      }
      .sortedBy { it.first }
      .map { it.second }
  }

  /**
   * The claims of [use] whose volume is [VOLUME_WARN] % full or more, or [VOLUME_FULL] % of its
   * inodes, the fullest first. A volume that shares a larger disk with its node (a local path) is
   * left out: its fill is the node's disk, which the node tells (DiskPressure).
   */
  fun volumes(use: VolumeUse): List<AttentionItem> =
    use.fills.values
      .filter { !it.shared }
      .mapNotNull { f ->
        val percent = f.percent.toInt()
        val inodes = f.inodePercent?.toInt()
        if (percent < VOLUME_WARN && (inodes ?: 0) < VOLUME_FULL) return@mapNotNull null
        AttentionItem.VolumeFilling(f.namespace, f.claim, percent, inodes, f.usedBytes, f.capacityBytes, f.pods)
      }
      .sortedWith(compareBy<AttentionItem.VolumeFilling>({ it.severity }, { -maxOf(it.percent, it.inodePercent ?: 0) }, { it.namespace }, { it.name }))

  /** The alerting rules of [groups] that failed their last evaluation, as one item; null when none did. */
  fun alertRules(engine: String, groups: List<RuleGroup>): AttentionItem.AlertRules? {
    val rules = groups.flatMap { it.rules }.filter { it.type == "alerting" }
    val failing = rules.filter { it.health == "err" }
    if (failing.isEmpty()) return null
    return AttentionItem.AlertRules(engine, failing.size, rules.size, failing.firstNotNullOfOrNull { it.lastError.trim().ifEmpty { null } })
  }

  /** The one item for what several engines say of their rules: an engine with no rule evaluated first, else the failures of all together. */
  fun alertRules(items: List<AttentionItem.AlertRules>): AttentionItem.AlertRules? =
    if (items.size < 2) items.firstOrNull()
    else
      items.firstOrNull { it.blind }
        ?: AttentionItem.AlertRules(items.map { it.engine }.distinct().joinToString(), items.sumOf { it.failing }, items.sumOf { it.total }, items.firstNotNullOfOrNull { it.error })

  /** The [AmAlert.critical] ones of [alerts], one item per alert name, by name, its instances the oldest first. The others stay behind the alerts tile. */
  fun alerts(alerts: List<AmAlert>): List<AttentionItem.Alert> =
    alerts
      .filter { it.critical }
      .sortedWith(compareBy({ it.startsAt.orEmpty() }, { it.fingerprint }))
      .groupBy { it.name }
      .map { (name, of) -> AttentionItem.Alert(name, of.map { AlertInstance(it.fingerprint, it.summary, subjectOf(it), it.machine) }) }
      .sortedBy { it.name }

  /** The object [alert] names, when it is of a kind an item can be about; a namespaced one needs the alert's namespace. */
  private fun subjectOf(alert: AmAlert): Subject? {
    val name = alert.target ?: return null
    val kind = ALERT_KINDS[alert.targetLabel] ?: return null
    if (kind == "Node") return Subject(kind, "", name)
    return alert.targetNamespace?.let { Subject(kind, it, name) }
  }

  /**
   * [items] with each alert instance about an object that has an item of its own told there
   * instead: that item is the thing to open, and the alert is one more line on it. An alert
   * keeps the instances that name no listed object, and leaves the list when none is left.
   */
  fun foldAlerts(items: List<AttentionItem>): Folded {
    if (items.none { it is AttentionItem.Alert }) return Folded(items, emptyMap())
    val owner = HashMap<Subject, String>()
    for (item in items) item.subjects.forEach { owner.putIfAbsent(it, item.id.key) }
    val told = LinkedHashMap<String, MutableList<String>>()
    val kept =
      items.mapNotNull { item ->
        if (item !is AttentionItem.Alert) return@mapNotNull item
        val (folded, own) = item.instances.partition { it.target in owner }
        folded.forEach { i -> told.getOrPut(owner.getValue(i.target!!)) { mutableListOf() }.let { if (item.name !in it) it += item.name } }
        if (own.size == item.instances.size) item else if (own.isEmpty()) null else item.copy(instances = own)
      }
    return Folded(kept, told)
  }

  /** The objects an item is about, as an alert would name them: a workload and its pods, a node, a claim. */
  val AttentionItem.subjects: List<Subject>
    get() =
      when (this) {
        is AttentionItem.FailingWorkload -> subjects(workload, pods.map { it.metadata.name })
        is AttentionItem.Unschedulable -> subjects(workload, pods.map { it.metadata.name })
        is AttentionItem.StuckDeletion -> subjects(workload, pods)
        is AttentionItem.StuckStarting -> subjects(workload, pods)
        is AttentionItem.NotReadyWorkload -> subjects(workload, pods)
        is AttentionItem.ShortWorkload -> subjects(workload, emptyList())
        is AttentionItem.FailedJob -> listOf(Subject("Job", namespace, name))
        is AttentionItem.FailingCronJob -> listOf(Subject("CronJob", namespace, name))
        is AttentionItem.NodeNotReady -> listOf(Subject("Node", "", node.metadata.name))
        is AttentionItem.NodePressure -> listOf(Subject("Node", "", node))
        is AttentionItem.NodeCordoned -> listOf(Subject("Node", "", node))
        is AttentionItem.TalosServices -> listOf(Subject("Node", "", machine))
        is AttentionItem.TalosTime -> listOf(Subject("Node", "", machine))
        is AttentionItem.TalosStage -> listOf(Subject("Node", "", machine))
        is AttentionItem.PendingClaim -> listOf(Subject("PersistentVolumeClaim", namespace, name))
        is AttentionItem.VolumeFilling -> listOf(Subject("PersistentVolumeClaim", namespace, name))
        is AttentionItem.Scrape -> subjects
        else -> emptyList()
      }

  private fun subjects(workload: WorkloadRef, pods: List<String>): List<Subject> =
    listOf(Subject(workload.kind, workload.namespace, workload.name)) + pods.map { Subject("Pod", workload.namespace, it) }

  /** The items of Now: [core] then [parts] in their order, Talos services told on their node, NodePools only while pods wait, worst first, the worst alone of two with one [ItemId]. */
  fun listed(core: List<AttentionItem>, vararg parts: List<AttentionItem>): List<AttentionItem> = withWaiting(foldTalos(core + parts.flatMap { it })).sortedBy { it.severity.ordinal }.distinctBy { it.id }

  /**
   * [items] with each NodePool that launches nothing counting the pods that wait for a node, and
   * left out when none does: a pool at its limits with nothing waiting is working as planned.
   */
  fun withWaiting(items: List<AttentionItem>): List<AttentionItem> {
    if (items.none { it is AttentionItem.NodePool }) return items
    val waiting = items.filterIsInstance<AttentionItem.Unschedulable>().sumOf { it.pods.size }
    return items.mapNotNull { if (it is AttentionItem.NodePool) it.takeIf { waiting > 0 }?.copy(pending = waiting) else it }
  }

  /**
   * [items] with the unhealthy Talos services of a machine whose node is not ready told on that
   * node's item: one machine, one card.
   */
  fun foldTalos(items: List<AttentionItem>): List<AttentionItem> {
    val down = items.filterIsInstance<AttentionItem.NodeNotReady>().map { it.node.metadata.name }.toSet()
    val services = items.filterIsInstance<AttentionItem.TalosServices>().filter { it.machine in down }.associate { it.machine to it.services }
    if (services.isEmpty()) return items
    return items.mapNotNull { item ->
      when {
        item is AttentionItem.TalosServices && item.machine in down -> null
        item is AttentionItem.NodeNotReady -> services[item.node.metadata.name]?.let { item.copy(talosServices = it) } ?: item
        else -> item
      }
    }
  }

  /** The Talos machines with a service that is not healthy, from what each one answered: its name, where it is reached, its unhealthy services. */
  fun talosServices(machines: List<Triple<String, String?, List<String>>>): List<AttentionItem> =
    machines.filter { it.third.isNotEmpty() }.sortedBy { it.first }.map { (name, node, services) -> AttentionItem.TalosServices(name, node, services.sorted()) }

  /**
   * etcd when it raises an alarm, or when the loss of one more voting member would stop writes:
   * two voters, or one where the cluster has several control planes. A cluster built on a
   * single control plane never had a margin and is not listed for it. Null [members] (not read
   * yet) tell nothing about the margin.
   */
  fun etcd(members: List<TalosEtcdMember>?, alarms: List<String>, controlPlanes: Int, node: String?): List<AttentionItem> {
    val voters = members?.count { !it.isLearner } ?: 0
    val noMargin = voters > 0 && voters - (voters / 2 + 1) <= 0 && maxOf(voters, controlPlanes) > 1
    return if (alarms.isEmpty() && !noMargin) emptyList() else listOf(AttentionItem.Etcd(node, alarms.sorted(), voters, controlPlanes))
  }

  /**
   * The pods of [lines] worth reading whole, at most [DETAILED]: the failing and unschedulable
   * ones (container names, the scheduler's message), then the running ones not ready, whose
   * table line carries no time. Their workload is told by that time alone, so [NOT_READY_KEPT]
   * places are theirs whatever fails; and one pod of each workload goes before a second of any.
   */
  fun troubled(lines: List<KubePod>, jobsOver: Set<Pair<String, String>> = emptySet()): List<KubePod> {
    val failing = eachWorkloadFirst(lines.filter { (it.problem != null || it.isUnschedulable) && !ofJobOver(it, jobsOver) })
    val notReady = eachWorkloadFirst(lines.filter { it.problem == null && it.status.phase == "Running" && it.status.containerStatuses.any { c -> !c.ready } })
    val first = failing.take(DETAILED - minOf(notReady.size, NOT_READY_KEPT))
    return first + notReady.take(DETAILED - first.size)
  }

  /** Whether [pod] is one of a Job of [jobsOver] ([JobHistory.over]): that it failed is no trouble any more. */
  fun ofJobOver(pod: KubePod, jobsOver: Set<Pair<String, String>>): Boolean = jobsOver.isNotEmpty() && pod.workload.let { it.kind == "Job" && (it.namespace to it.name) in jobsOver }

  /** [pods] with the first of each workload, then the second of each, and so on. */
  private fun eachWorkloadFirst(pods: List<KubePod>): List<KubePod> =
    pods.groupBy { it.workload }.values.flatMap { group -> group.mapIndexed { i, pod -> i to pod } }.sortedBy { it.first }.map { it.second }

  /** At most this many troubled pods are read whole each poll. */
  const val DETAILED = 20

  /** Of [DETAILED], how many are kept for running pods that are not ready. */
  private const val NOT_READY_KEPT = 8

  /**
   * [lines] with, for each running pod still not ready, since when it was not when it was [read]
   * whole before: the line does not say, and its workload would leave Now until it is read again.
   */
  fun withTimesOf(lines: List<KubePod>, read: List<KubePod>): List<KubePod> {
    val since = read.filter { it.metadata.uid.isNotEmpty() && it.notReadySince != null }.associate { it.metadata.uid to it.status.conditions.first { c -> c.type == "Ready" } }
    if (since.isEmpty()) return lines
    return lines.map { line ->
      val ready = since[line.metadata.uid]?.takeIf { line.status.phase == "Running" && line.problem == null && line.status.containerStatuses.any { c -> !c.ready } } ?: return@map line
      line.copy(status = line.status.copy(conditions = line.status.conditions.filter { it.type != "Ready" } + ready))
    }
  }

  /**
   * [lines] with each pod read whole in [whole] (by name and namespace) in the place of its
   * line. A line that tells a failure stands when the whole pod tells none: a crash loop read
   * while its container runs for a moment is still a crash loop, as its line worked out.
   * Unless it was replaced since: then it is no trouble.
   */
  fun withDetails(lines: List<KubePod>, whole: Map<Pair<String, String?>, KubePod>): List<KubePod> =
    lines.map { line -> whole[line.metadata.name to line.metadata.namespace]?.takeIf { it.problem != null || line.problem == null || it.replaced } ?: line }

  /** When a failing pod last stopped, or when it started where the pod does not say. */
  private fun failedAt(pod: KubePod): Instant? =
    (pod.status.containerStatuses + pod.status.initContainerStatuses).mapNotNull { c -> c.state.terminated?.finishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() } }.maxOrNull() ?: pod.startedAt

  /**
   * The Argo CD applications that need a person, the degraded and missing first, then by name:
   * the ones that do not run as their source says, the ones out of sync, and the ones Argo CD
   * reports an error on, which may be neither (an app it cannot compare keeps its last health).
   * So are the ones whose health Argo CD cannot tell, past [NEW_APP_GRACE] of their creation
   * when they date it, and the ones Progressing for over [PROGRESSING_GRACE]; an app that does
   * not say since when it is Progressing is not listed for it. So are the ones whose sync has run
   * for over [PROGRESSING_GRACE], whatever their health: the sync waits on something that does
   * not come (a hook that hangs, a resource that never turns healthy). While a sync runs within
   * that time, an app out of sync or missing what the sync has not created yet is as expected:
   * [argoUnderWay] tells it.
   */
  fun argo(apps: List<ArgoApp>, now: Instant): List<AttentionItem.GitOpsApp> =
    apps
      .mapNotNull { app ->
        val states = Argo.states(app)
        val created = app.metadata.creationTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val unknown = ArgoAppState.UNKNOWN in states && (created == null || Duration.between(created, now) > NEW_APP_GRACE)
        val stuck = Argo.progressingSince(app)?.takeIf { Duration.between(it, now) > PROGRESSING_GRACE }
        val running = ArgoProgress.runningSince(app)
        val syncing = running?.takeIf { Duration.between(it, now) > PROGRESSING_GRACE }
        val underWay = running != null && syncing == null
        val degraded = app.health == "Degraded" || (app.health == "Missing" && !underWay)
        val outOfSync = ArgoAppState.OUT_OF_SYNC in states && !underWay
        if (!degraded && !outOfSync && ArgoAppState.ERROR !in states && !unknown && stuck == null && syncing == null) return@mapNotNull null
        val error = app.status.conditions.firstOrNull(Argo::isError)
        AttentionItem.GitOpsApp(app.metadata.name, app.metadata.namespace, app.sync, app.health, error?.type, error?.message?.trim()?.ifEmpty { null }, stuck?.toString(), syncing?.toString())
      }
      .sortedWith(compareBy({ it.severity }, { it.name }, { it.namespace }))

  /**
   * The Argo CD applications with something under way that [argo] does not list: an operation
   * asked, running or terminating, then the apps Progressing, each the longest under way first.
   * Only a busy app's operation is worked out, so a large list costs little.
   */
  fun argoUnderWay(apps: List<ArgoApp>, now: Instant): List<AttentionItem.ArgoUnderWay> {
    val listed = argo(apps, now).mapTo(mutableSetOf()) { it.namespace to it.name }
    return apps
      .filter { (it.metadata.namespace to it.metadata.name) !in listed }
      .mapNotNull { app ->
        val sync = app.takeIf { it.busy }?.let(ArgoProgress::sync)?.takeIf { it.stage.running }
        when {
          sync != null -> AttentionItem.ArgoUnderWay(app.metadata.name, app.metadata.namespace, sync.stage, sync.synced, sync.total, sync.step, sync.wave, sync.startedAt?.toString())
          app.health == "Progressing" -> AttentionItem.ArgoUnderWay(app.metadata.name, app.metadata.namespace, since = Argo.progressingSince(app)?.toString())
          else -> null
        }
      }
      .sortedWith(compareBy<AttentionItem.ArgoUnderWay>({ it.stage == null }, { it.since == null }, { it.since?.let(Instant::parse) }, { it.name }, { it.namespace }))
  }

  /** The kubeconfig's client certificate [end] as an item at [now] (seconds) when it is in its last days or over; none otherwise. */
  fun kubeconfigCertificate(end: CertificateEnd?, now: Long): List<AttentionItem> =
    when (end?.left(now)) {
      null,
      CertificateEnd.Left.Fine -> emptyList()
      CertificateEnd.Left.Over -> listOf(AttentionItem.KubeconfigCertificate(end.expires, ended = true))
      is CertificateEnd.Left.Soon -> listOf(AttentionItem.KubeconfigCertificate(end.expires, ended = false))
    }

  /** The cert-manager Certificates of a list answer (its `items`) that need a person, failing first. */
  fun certificates(items: List<JsonObject>, now: Instant): List<AttentionItem> =
    troubled(items) { IntegrationPages.certificateTrouble(it, now) }.map { (namespace, name, t) -> AttentionItem.Certificate(namespace, name, t.message, t.failing) }

  /** The CloudNativePG Clusters of a list answer (its `items`) that need a person, failing first. */
  fun databases(items: List<JsonObject>, now: Instant): List<AttentionItem> =
    troubled(items) { IntegrationPages.databaseTrouble(it, now) }.map { (namespace, name, t) -> AttentionItem.Database(namespace, name, t.message, t.failing) }

  /**
   * The Flux objects of [kind] (Kustomization, HelmRelease, a source) of a list answer (its
   * `items`) that need a person, failing first. One that [before], the last read, listed as
   * failing stays as it was while it tries again: it neither healed nor failed since. One that
   * waits for another that is listed, or that waits itself, is left out: that one says why.
   */
  fun flux(kind: String, items: List<JsonObject>, now: Instant, before: List<AttentionItem> = emptyList()): List<AttentionItem.Flux> {
    val failed = before.filterIsInstance<AttentionItem.Flux>().filter { it.kind == kind && it.failing }.associateBy { it.namespace to it.name }
    val trying = if (failed.isEmpty()) emptyList() else items.filter(IntegrationPages::fluxReconciling).mapNotNull { failed[named(it)] }
    val held = trying.mapTo(HashSet()) { it.namespace to it.name }
    val troubles = items.filter { IntegrationPages.fluxWaits(it) || (named(it) !in held && IntegrationPages.fluxTrouble(it, now) != null) }.mapTo(HashSet(), ::named) + held
    val told = items.filter { IntegrationPages.fluxWaits(it) && IntegrationPages.fluxDependsOn(it).any { on -> on in troubles } }.mapTo(HashSet(), ::named)
    val found = troubled(items.filter { named(it) !in held && named(it) !in told }) { IntegrationPages.fluxTrouble(it, now) }.map { (namespace, name, t) -> AttentionItem.Flux(kind, namespace, name, t.message, t.failing) }
    return (trying + found).sortedWith(compareBy({ !it.failing }, { it.namespace }, { it.name }))
  }

  /**
   * The Flux [sources], by kind, that need a person: what they feed stays Ready at the revision
   * it has, so nothing else tells that no change is deployed any more. A HelmRepository of type
   * `oci` has no state of its own, and a HelmChart is left out when its HelmRelease, in
   * [deployed], or the source it is read from says why already.
   */
  fun fluxSources(sources: List<Pair<String, List<JsonObject>>>, deployed: List<AttentionItem.Flux>, now: Instant, before: List<AttentionItem> = emptyList()): List<AttentionItem.Flux> {
    val (charts, others) = sources.partition { it.first == HELM_CHART }
    val listed = others.flatMap { (kind, items) -> flux(kind, items.filter { ((it["spec"] as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull != "oci" }, now, before) }
    val told = listed.filter { it.failing }.mapTo(HashSet()) { Triple(it.kind, it.namespace, it.name) }
    // The helm-controller names the chart it makes after the namespace and the name of its release.
    val releases = deployed.filter { it.kind == "HelmRelease" }.mapTo(HashSet()) { "${it.namespace}-${it.name}" }
    val own =
      charts.flatMap { it.second }.filter { chart ->
        val (namespace, name) = named(chart)
        name !in releases && IntegrationPages.chartSource(chart)?.let { (kind, source) -> Triple(kind, namespace, source) in told } != true
      }
    return listed + flux(HELM_CHART, own, now, before)
  }

  private const val HELM_CHART = "HelmChart"

  /** The namespace and the name of [obj]. */
  private fun named(obj: JsonObject): Pair<String, String> {
    val meta = obj["metadata"] as? JsonObject
    fun field(key: String) = (meta?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    return field("namespace") to field("name")
  }

  /** What of Crossplane needs a person, failing first: the packages, which every composite needs, then the composites. */
  fun crossplane(read: CrossplaneLists, now: Instant): List<AttentionItem> =
    (read.packages.flatMap { (kind, items) -> troubled(items) { CrossplanePages.packageTrouble(it, now) }.map { (_, name, t) -> AttentionItem.Crossplane(kind, CrossplanePages.PACKAGES, "", name, t.message, t.failing, Reason.PACKAGE) } } +
        read.composites.flatMap { (type, items) ->
          troubled(items) { CrossplanePages.compositeTrouble(it, now) }.map { (namespace, name, t) -> AttentionItem.Crossplane(type.kind, type.group, namespace, name, t.message, t.failing, if (t.failing) Reason.FAILING else Reason.DEGRADED) }
        })
      .sortedBy { it.severity }

  /**
   * What of Velero needs a person, from the list answers (their `items`) of its Schedules,
   * Backups, BackupStorageLocations and Restores: failing first. The backups that failed in the
   * last day are one item per schedule ([VeleroPages.failedBackups]); a schedule told for them is
   * not told again for its last backup.
   */
  fun velero(schedules: List<JsonObject>, backups: List<JsonObject>, locations: List<JsonObject>, restores: List<JsonObject>, now: Instant): List<AttentionItem> {
    fun meta(o: JsonObject, key: String) = ((o["metadata"] as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    val failed =
      VeleroPages.failedBackups(backups, now).map { f ->
        val count = f.failed + f.partial
        val message = if (f.schedule != null) plural(R.plurals.velero_backups_failed, count, count, ObjectFacts.ago(f.at, now)) else VeleroPages.backupPhase(f.phase)
        AttentionItem.Velero(
          if (f.schedule != null) "Schedule" else "Backup",
          f.namespace,
          f.schedule ?: f.newest,
          f.reason?.let { message + ": $it" } ?: message,
          failing = f.failed > 0,
          trouble = if (f.failed > 0) VeleroTrouble.BACKUP_FAILED else VeleroTrouble.BACKUP_PARTIAL,
        )
      }
    val told = failed.filter { it.kind == "Schedule" }.map { it.namespace to it.name }.toSet()
    val bySchedule = backups.groupBy { b -> meta(b, "namespace") to ((b["metadata"] as? JsonObject)?.get("labels") as? JsonObject)?.get(VeleroPages.SCHEDULE_LABEL)?.let { (it as? JsonPrimitive)?.contentOrNull } }
    fun found(kind: String, items: List<JsonObject>, find: (JsonObject) -> VeleroTrouble.Found?) =
      items.mapNotNull { o -> find(o)?.let { f -> AttentionItem.Velero(kind, meta(o, "namespace"), meta(o, "name"), f.message, f.failing, f.trouble) } }
    val late =
      found("Schedule", schedules) { s -> VeleroPages.scheduleTrouble(s, bySchedule[meta(s, "namespace") to meta(s, "name")].orEmpty(), now) }
        .filter { it.trouble != VeleroTrouble.LAST_FAILED || (it.namespace to it.name) !in told }
    val unreachable = found("BackupStorageLocation", locations) { VeleroPages.locationTrouble(it, now) }
    val restoring = found("Restore", restores) { VeleroPages.restoreTrouble(it, now) }
    return (unreachable + failed + late + restoring).sortedWith(compareBy({ it.severity }, { it.namespace }, { it.name }))
  }

  /**
   * What of Kopiur needs a person, from the list answers (their `items`) of its
   * SnapshotSchedules, Snapshots, Repositories, ClusterRepositories, Restores and Maintenances:
   * failing first. The snapshots that failed in the last day are one item per schedule, or per
   * policy for the ones made by hand ([KopiurPages.failedSnapshots]); a snapshot that waits is
   * left out when its repository is told already.
   */
  fun kopiur(schedules: List<JsonObject>, snapshots: List<JsonObject>, repositories: List<JsonObject>, restores: List<JsonObject>, maintenances: List<JsonObject>, now: Instant): List<AttentionItem> {
    fun meta(o: JsonObject, key: String) = ((o["metadata"] as? JsonObject)?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    fun found(items: List<JsonObject>, kind: (JsonObject) -> String, find: (JsonObject) -> KopiurTrouble.Found?) =
      items.mapNotNull { o -> find(o)?.let { f -> AttentionItem.Kopiur(kind(o), meta(o, "namespace"), meta(o, "name"), f.message, f.failing, f.trouble) } }
    val failed =
      KopiurPages.failedSnapshots(snapshots, now).map { f ->
        val message = KopiurPages.failedLine(f, now)
        AttentionItem.Kopiur(if (f.schedule != null) "SnapshotSchedule" else "Snapshot", f.namespace, f.schedule ?: f.newest, f.reason?.let { message + ": $it" } ?: message, failing = true, trouble = KopiurTrouble.SNAPSHOT_FAILED)
      }
    val unusable = found(repositories, { o -> if (meta(o, "namespace").isEmpty()) "ClusterRepository" else "Repository" }) { KopiurPages.repositoryTrouble(it, now) }
    val told = unusable.map { it.name }.toSet()
    val waiting =
      found(snapshots, { "Snapshot" }) { s ->
        val repository = ((((s["status"] as? JsonObject)?.get("resolved") as? JsonObject)?.get("repository") as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull
        if (repository != null && repository in told) null else KopiurPages.waiting(s, now)
      }
    val late = found(schedules, { "SnapshotSchedule" }) { KopiurPages.scheduleTrouble(it, now) }
    val restoring = found(restores, { "Restore" }) { KopiurPages.restoreTrouble(it, now) }
    val maintaining = found(maintenances, { "Maintenance" }) { KopiurPages.maintenanceTrouble(it) }
    return (unusable + failed + late + waiting + restoring + maintaining).sortedWith(compareBy({ it.severity }, { it.namespace }, { it.name }))
  }

  private fun troubled(items: List<JsonObject>, trouble: (JsonObject) -> Trouble?): List<Triple<String, String, Trouble>> =
    items
      .mapNotNull { o ->
        val (namespace, name) = named(o)
        trouble(o)?.let { Triple(namespace, name, it) }
      }
      .sortedWith(compareBy({ !it.third.failing }, { it.first }, { it.second }))
}
