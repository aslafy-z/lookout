package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.integrations.AlertObjects
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.RuleGroup
import java.time.Duration
import java.time.Instant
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

  /**
   * Pods of one workload whose containers fail to start or keep crashing; [removal] is a node of theirs a node autoscaler is
   * taking away, [on] the one machine they are all on while another machine is open, [stop] the probe or the hook the kubelet
   * stopped the first of them for ([KubeletStops]).
   */
  @Serializable
  data class FailingWorkload(val workload: WorkloadRef, val reason: String, val restarts: Int, val pods: List<KubePod>, val removal: NodeRemoval? = null, val on: String? = null, val stop: Txt? = null) : AttentionItem {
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
   * A CronJob that started no run when one was [due]. Its last run started at [since], null when
   * it never had one; [holding] is that run when it has not ended and lets no other start.
   */
  @Serializable
  data class MissedRuns(val namespace: String, val name: String, val since: String?, val due: String, val holding: String?) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * A CronJob whose runs do not end: [running] of them at once, the first of them since [since];
   * or each [replaced] by the next one, none having completed since [since], null when none ever did.
   */
  @Serializable
  data class EndlessRuns(val namespace: String, val name: String, val running: Int, val since: String?, val replaced: Boolean) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * Pods of one workload that the scheduler cannot place, or that [unseen], the scheduler they
   * ask for, wrote nothing on; [asked] are their rules that the message says nodes were left out
   * for ([PodTrouble.asked]). [scaleUp] is what a node autoscaler said last about one of them
   * (`NotTriggerScaleUp: ...`), as [ScaleUpEvents.lastOfPods] keeps it.
   */
  @Serializable
  data class Unschedulable(val workload: WorkloadRef, val message: String?, val pods: List<KubePod>, val scaleUp: String? = null, val unseen: String? = null, val asked: Txt? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN

    /** Why its pods have no node; null when neither the scheduler nor its silence says. */
    val why: Txt?
      get() = message?.let { PodTrouble.refused(it, asked) } ?: unseen?.let { txt(R.string.pod_unseen, it) }
  }

  /**
   * A node whose kubelet is not ready; [talosServices] are the Talos services of that machine that
   * are not healthy, [talosWhy] why the first to look at is not, [held] what would be an item of its own if its pods were not all on such nodes.
   * [zone] is its zone when every node there is silent while one of another zone is ready: the zone may be what fails.
   */
  @Serializable
  data class NodeNotReady(
    val node: KubeNode,
    val talosServices: List<String> = emptyList(),
    val held: List<HeldPods> = emptyList(),
    val talosWhy: String? = null,
    val zone: String? = null,
  ) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * A node whose kubelet reports it short of memory, disk or process ids: [conditions] are the ones
   * that are true, [waiting] the pods without a node that the scheduler kept off one for the same.
   * [disk] is how full its disk is; without anything it reports, it is nearly full and nothing was put out yet.
   * [problems] are the other conditions it reports against itself ([KubeNode.problems]), and [said] what the first says.
   */
  @Serializable
  data class NodePressure(val node: String, val conditions: List<String>, val waiting: Int = 0, val disk: DiskFill? = null, val problems: List<String> = emptyList(), val said: String? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN

    /** Whether its disk is the one thing told, by its fill alone. */
    val onlyDisk: Boolean
      get() = conditions.isEmpty() && problems.isEmpty()
  }

  /** A node closed to new pods [since] longer than [Attention.CORDON_GRACE]: maintenance that may have been forgotten. */
  @Serializable
  data class NodeCordoned(val node: String, val since: String) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A ready node that [taint], a startup taint, keeps closed to new pods [since] longer than [Attention.TAINT_GRACE]: what was to take it away never started. */
  @Serializable
  data class NodeClosed(val node: String, val taint: String, val since: String) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** Some [pods] of one [workload] that do not get where they should; [lost] are the machines they are on when none of those is ready. */
  @Serializable
  sealed interface OfPods : AttentionItem {
    val workload: WorkloadRef
    val pods: List<String>
    val lost: List<String>
  }

  /**
   * Pods of one workload asked to go that are still there; [since] is when the first of them was
   * asked to go. [lost] are the machines they are on when none of those is ready: only a kubelet
   * that answers ends a pod.
   */
  @Serializable
  data class StuckDeletion(override val workload: WorkloadRef, override val pods: List<String>, val since: String, val removal: NodeRemoval? = null, override val lost: List<String> = emptyList()) : OfPods {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * Pods of one workload placed on a node [since] longer than [Attention.STARTING_GRACE] ago whose
   * containers have not started: [reason] is where they wait ("ContainerCreating", "Init:0/2"),
   * [warning] the last warning event about one of them ("FailedAttachVolume: …"), if any, [lost]
   * the machines they are on when none of those is ready, [on] the one machine they are all on
   * while another machine is open.
   */
  @Serializable
  data class StuckStarting(
    override val workload: WorkloadRef,
    val reason: String,
    override val pods: List<String>,
    val since: String,
    val warning: String? = null,
    val removal: NodeRemoval? = null,
    override val lost: List<String> = emptyList(),
    val on: String? = null,
  ) : OfPods {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * Pods of one workload running but not ready [since] longer than [Attention.NOT_READY_GRACE]:
   * they take no traffic. [warning] is the last warning event about one of them, when there is
   * one ("Readiness probe failed: …"), [lost] the machines they are on when none of those is
   * ready, [on] the one machine they are all on while another machine is open, [gate] what keeps
   * one of them out though its containers are ready.
   */
  @Serializable
  data class NotReadyWorkload(
    override val workload: WorkloadRef,
    override val pods: List<String>,
    val since: String,
    val warning: String? = null,
    val removal: NodeRemoval? = null,
    override val lost: List<String> = emptyList(),
    val on: String? = null,
    val gate: ClosedGate? = null,
  ) : OfPods {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * A Deployment, StatefulSet, DaemonSet or Job with [available] of the [desired] pods it wants and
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
   * cluster has no such class, and [warning] is the last warning event about it, "Reason: message".
   */
  @Serializable
  data class PendingClaim(val namespace: String, val name: String, val since: String, val storageClass: String?, val classMissing: Boolean, val warning: String? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A PersistentVolumeClaim whose volume no longer exists. */
  @Serializable
  data class LostClaim(val namespace: String, val name: String) : AttentionItem {
    override val severity: Severity
      get() = Severity.FAIL
  }

  /**
   * A PersistentVolumeClaim being deleted [since] longer than [Attention.LEAVING_GRACE], held by
   * its [finalizers]: until it goes, its data can still be saved. [policy] is the reclaim policy
   * of its volume, null when it has none or it could not be read.
   */
  @Serializable
  data class LeavingClaim(val namespace: String, val name: String, val since: String, val finalizers: List<String>, val policy: String? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A volume without its [claim], deleted [since] then, whose storage was to be deleted with it and is still there, with what its driver [said] of it. */
  @Serializable
  data class VolumeLeft(val name: String, val namespace: String, val claim: String, val since: String, val said: String? = null) : AttentionItem {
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
   * With [lost], that many alerts fire in [engine] and none reached what sends them; when that
   * is [down], [engine] is its name. In each case an alert count of zero does not mean nothing is wrong.
   */
  @Serializable
  data class AlertRules(val engine: String, val failing: Int, val total: Int, val error: String?, val lost: Int? = null, val down: Boolean = false) : AttentionItem {
    val title: Txt
      get() = txt(if (lost != null) R.string.now_alerts_lost_title else R.string.now_rules_title)

    /** How many rules fail or alerts are lost, and where. */
    val said: Txt
      get() =
        when {
          down -> txt(R.string.now_alerts_unsent, engine)
          lost != null -> plural(R.plurals.now_alerts_lost, lost, lost, engine)
          total == 0 -> txt(R.string.now_rules_down, engine)
          else -> plural(R.plurals.now_rules_failing, total, failing, total, engine)
        }

    /** No rule is evaluated, or no alert is sent: every alert is silent. */
    val blind: Boolean
      get() = total == 0 || failing == total

    override val severity: Severity
      get() = if (blind) Severity.FAIL else Severity.WARN
  }

  /**
   * What an integration module ([casa.nerds.lookout.integrations.IntegrationModule]) tells of an
   * object, which the item opens unless it [opens] another. [event] is what happened to it, said
   * before [message] with its age. [about] are other objects its trouble is with, which an alert
   * about them is folded into. [place] is what it belongs to when it has no [namespace]. [title]
   * is what it goes by where its name says less. With [waits] it stands only while pods wait for
   * a node, and that is how many do. [holds] is how many objects cannot go on, or get no change,
   * until it is well again. [standsFor] are those of them that are not well because of it and
   * have no item of their own: an alert about one, or a pin of it, goes by this item. [trouble] is the
   * module's own word: items in the same one share a card, and a snooze ends when it changes.
   * One [underWay] needs no person yet.
   */
  @Serializable
  data class OfModule(val integration: IntegrationKind, val kind: String, val group: String, val namespace: String, val name: String, val message: Txt, val failing: Boolean, val trouble: String, val opens: ModuleObject? = null, val event: ModuleEvent? = null, val about: List<Subject> = emptyList(), val place: String = "", val waits: Int? = null, val holds: Int = 0, val standsFor: List<Subject> = emptyList(), val title: Txt? = null, val underWay: Boolean = false) : AttentionItem {
    override val severity: Severity
      get() = if (underWay) Severity.UNDER_WAY else if (failing) Severity.FAIL else Severity.WARN
  }

  /**
   * The client certificate, or the [token], of the kubeconfig Lookout reads the cluster with, in
   * its last days or [ended]: once over, the API server refuses it.
   */
  @Serializable
  data class KubeconfigCertificate(val expires: Long, val ended: Boolean, val token: Boolean = false) : AttentionItem {
    override val severity: Severity
      get() = if (ended) Severity.FAIL else Severity.WARN
  }

  /**
   * The certificate the server of the kubeconfig shows, in its last days, or [ended] while a
   * connection made before still answers: whatever checks it no longer connects after [expires].
   */
  @Serializable
  data class ServerCertificate(val expires: Long, val ended: Boolean) : AttentionItem {
    override val severity: Severity
      get() = if (ended) Severity.FAIL else Severity.WARN
  }

  /**
   * The clock of this device is [minutes] ahead of the server's, or behind when that is negative.
   * One of the two is wrong: ages and waits are counted with both.
   */
  @Serializable
  data class ClocksApart(val minutes: Long) : AttentionItem {
    /** Which of the two is ahead, and by how much. */
    val said: Txt
      get() = txt(if (minutes > 0) R.string.now_clock_ahead else R.string.now_clock_behind, ObjectFacts.age(Duration.ofMinutes(minutes).abs()))

    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * An admission webhook configuration ([kind] Mutating or ValidatingWebhookConfiguration, named
   * [name]) whose [webhooks] call Services that have no ready endpoint. When one of them fails
   * closed ([failClosed]) the writes it catches are turned down, a rollout of what it checks
   * stalls: [services] are the Services of those, and [skipped] the Services of the ones down
   * that fail open. Otherwise [services] are those of the ones down, whose writes go through
   * unchecked, and [skipped] is empty. [expired] are those of [services] that may well answer, but
   * whose webhooks trust a CA certificate that has ended.
   */
  @Serializable
  data class Webhook(val kind: String, val name: String, val webhooks: List<String>, val services: List<String>, val failClosed: Boolean, val skipped: List<String> = emptyList(), val expired: List<String> = emptyList()) : AttentionItem {
    override val severity: Severity
      get() = if (failClosed) Severity.FAIL else Severity.WARN
  }

  /**
   * The certificate requests of one [requester] to one [signer] that wait for an approval: how
   * many ([count]), the newest of them ([request]), and [since] when the first waits.
   */
  @Serializable
  data class WaitingRequest(val requester: String, val signer: String, val request: String, val count: Int, val since: String) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * A workload with [count] pods made in a day and evicted by their machines ([Evictions]): it runs
   * between two of them, and the next goes the same way.
   */
  @Serializable
  data class EvictedAgain(val workload: WorkloadRef, val count: Int) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * A workload with a container that fails again and again and runs in between ([RepeatedFailures]):
   * its [pods], how many [restarts] in all, when the [last] one was and [why].
   */
  @Serializable
  data class RestartsAgain(val workload: WorkloadRef, val pods: List<String>, val restarts: Int, val last: String, val why: Txt) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** An object of a kind Lookout does not know that says it is not ready ([OtherKinds]): [since] when the cluster tells it, and what [said] why. */
  @Serializable
  data class NotReadyObject(val kind: String, val group: String, val namespace: String, val name: String, val since: String? = null, val said: String? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** A Service that asks for a load balancer and has no address, with what [said] why. */
  @Serializable
  data class NoAddress(val namespace: String, val name: String, val said: String? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * An autoscaler that has not set the replicas of its workload as it should [since]: its metrics are
   * not read ([unread]), it cannot scale, or it asks for more than its maximum, [most]. [message] is what
   * the cluster says of it, "Reason: message", or the metric that asks for more, against its target.
   */
  @Serializable
  data class StuckAutoscaler(val namespace: String, val name: String, val unread: Boolean, val since: String, val message: String?, val most: Int? = null) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /** The namespace [name], asked to go at [since] and still there, with what holds it. */
  @Serializable
  data class StuckNamespace(val name: String, val since: String, val hold: NamespaceHold = NamespaceHold()) : AttentionItem {
    override val severity: Severity
      get() = Severity.WARN
  }

  /**
   * An API of a Service that does not answer ([service], `namespace/name`), by its APIService
   * [name], with the others of that Service that do not either ([others]) and what the API server
   * says of it. Its kinds are out of reach, and a namespace deleted meanwhile stays: its deletion
   * asks every API what it holds there.
   */
  @Serializable
  data class ApiDown(val name: String, val others: List<String>, val service: String, val message: String?) : AttentionItem {
    override val severity: Severity
      get() = Severity.FAIL
  }

  /** The DNS of the cluster with nothing to answer behind it, [since] then when its endpoints say: no name resolves in a pod, and what asks for one fails after it. */
  @Serializable
  data class NoDns(val since: String?) : AttentionItem {
    override val severity: Severity
      get() = Severity.FAIL
  }

  /** The [part] of the control plane ([ControlPlane]) that has not run [since] then: what it does for the cluster is not done any more. */
  @Serializable
  data class NoControl(val part: String, val since: String) : AttentionItem {
    override val severity: Severity
      get() = Severity.FAIL
  }
}

/** An object an item of a module opens. */
@Serializable data class ModuleObject(val kind: String, val group: String, val namespace: String, val name: String)

/** What happened to the object of a module's item, and when, or since when it has been so ([lasting]): its age is worked out where it is drawn. */
@Serializable data class ModuleEvent(val said: Txt, val at: String, val lasting: Boolean = false)

/**
 * The tile of a module on Now: its [value], null until it is read, what that counts, and what it
 * [opens]: with no name, the objects of the kind in Search; null for a module with a screen of
 * its own. It is [refused] while the credentials may not make its read.
 */
@Serializable data class ModuleTile(val value: Txt?, val label: Txt, val opens: ModuleObject? = null, val refused: Boolean = false)

/**
 * The [pods] of [workload] that a machine which is not ready keeps from starting, serving or
 * going. [blocked] when a person has to delete them: a StatefulSet makes no other pod while the one
 * that was asked to go is there.
 */
@Serializable data class HeldPods(val workload: WorkloadRef, val pods: List<String>, val blocked: Boolean = false)

/** A node a node autoscaler is taking away ([by], its name), told on the items of the pods it holds. */
@Serializable data class NodeRemoval(val node: String, val by: String)

/** One firing instance of an alert: the fingerprint its page goes by, what it says, the object it names, the host of the [machine] it measured, and [since] when it fires. */
@Serializable data class AlertInstance(val fingerprint: String, val summary: String? = null, val target: Subject? = null, val machine: String? = null, val since: String? = null)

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

  /** A node ready for less than this may still be setting up. */
  val TAINT_GRACE: Duration = Duration.ofMinutes(10)

  /** A pod gone within this of the end of its grace period is a slow stop, not a stuck one. */
  val DELETION_GRACE: Duration = Duration.ofMinutes(10)

  /** A certificate request younger than this may wait for the controller that approves it. */
  val REQUEST_GRACE: Duration = Duration.ofMinutes(10)

  /** An autoscaler that sets nothing for less than this may wait for the first metrics of new pods. */
  val AUTOSCALER_GRACE: Duration = Duration.ofMinutes(10)

  /** A peak shorter than this passes with the replicas there are: the usual alert waits as long (KubeHpaMaxedOut). */
  val AUTOSCALER_HELD_GRACE: Duration = Duration.ofMinutes(15)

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

  /** A claim deleted while a pod mounts it goes with that pod, within this on a rollout: past it, it was forgotten. */
  val LEAVING_GRACE: Duration = Duration.ofHours(1)

  /** A volume this full, in percent of its bytes, needs a look. */
  const val VOLUME_WARN = 85

  /** A volume this full, in percent of its bytes or of its inodes, is about to refuse writes. */
  const val VOLUME_FULL = 95

  /** A rollout or a sync that waits on its resources ends within this, or something holds it. */
  val PROGRESSING_GRACE: Duration = Duration.ofMinutes(30)

  /** What a person holds for less than this (a source suspended, an app kept from syncing on its own) is a change under way. */
  val LEFT_OFF_GRACE: Duration = Duration.ofHours(24)

  /** A new app is assessed within this: until then its health is not known yet. */
  val NEW_APP_GRACE: Duration = Duration.ofMinutes(2)

  internal const val WAIT_FOR_CONSUMER = "WaitForFirstConsumer"

  /** Set by the scheduler on a claim once a pod that mounts it has a node. */
  internal const val SELECTED_NODE = "volume.kubernetes.io/selected-node"

  /**
   * [cronJobs] names the CronJob of each Job it started, by the Job's namespace and name: the
   * failing pods of those Jobs count as failed runs of their CronJob. [warnings] holds the last
   * warning event of each pod, by its namespace and name, told on a pod that does not start.
   * [replicas], with the Jobs that run ([JobHistory.counts]), and [workloadWarnings] find the workloads short of pods ([shortWorkloads]).
   * [jobsOver] are the Jobs whose failed pods are no trouble any more ([JobHistory.over]), and
   * [failedJobs] the ones that failed ([JobHistory.failed]), told where no pod of theirs is.
   * [scaleUps] holds what a node autoscaler said last about each pod ([ScaleUpEvents.lastOfPods]),
   * told on a pod the scheduler cannot place. [stops] holds the events of each pod that may tell
   * what the kubelet stopped a container for ([KubeletStops.byPod]). A pod in trouble on a node a node autoscaler is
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
    stops: Map<String, List<KubeEvent>> = emptyMap(),
  ): List<AttentionItem> {
    fun cronJobOf(w: WorkloadRef) = if (w.kind == "Job") cronJobs[w.namespace to w.name] else null
    val removing = NodeRemovals.of(nodes)
    val removalOf: (List<KubePod>) -> NodeRemoval? = { group -> if (removing.isEmpty()) null else group.firstNotNullOfOrNull { p -> p.spec.nodeName?.let { removing[it] } } }
    val silent = nodes.filterNot { it.isReady }.mapTo(HashSet()) { it.metadata.name }
    // An autoscaler that takes a machine away tells why it is not ready.
    val lostOf: (List<KubePod>) -> List<String> = { group -> group.map { it.spec.nodeName }.distinct().takeIf { on -> removalOf(group) == null && on.all { it in silent } }.orEmpty().filterNotNull().sorted() }
    val open = nodes.filter { n -> n.isReady && !n.spec.unschedulable && n.spec.taints.none { it.effect == "NoSchedule" || it.effect == "NoExecute" } }.map { it.metadata.name }
    val onlyOn: (List<KubePod>) -> String? = { group -> group.map { it.spec.nodeName }.distinct().singleOrNull()?.takeIf { on -> open.any { it != on } } }
    val (runs, others) = pods.filter { it.problem != null && !ofJobOver(it, jobsOver) }.groupBy { it.workload }.entries.partition { cronJobOf(it.key) != null }
    val failing =
      others
        .map { (workload, group) ->
          val worst = group.sortedByDescending { it.restarts }
          val stop = worst.first().let { pod -> stops[pod.metadata.uid]?.let { KubeletStops.of(pod, it) } }
          AttentionItem.FailingWorkload(workload, group.first().problem!!, group.sumOf { it.restarts }, worst, removalOf(group), onlyOn(group), stop)
        }
        // The newest trouble first: it is the one told in full, and an old loop has the most restarts.
        .sortedWith(compareByDescending<AttentionItem.FailingWorkload> { item -> item.pods.mapNotNull { it.failingSince }.minOrNull() ?: Instant.MIN }.thenByDescending { it.restarts })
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
        .filter { (it.isUnschedulable || it.unseenBy != null) && (it.startedAt?.let { s -> Duration.between(s, now) > PENDING_GRACE } ?: true) }
        .groupBy { it.workload }
        .map { (workload, group) ->
          val scaleUp = group.firstNotNullOfOrNull { scaleUps[it.metadata.namespace.orEmpty() to it.metadata.name] }
          AttentionItem.Unschedulable(workload, group.first().unschedulableMessage, group, scaleUp, group.first().unseenBy, PodTrouble.asked(group.first()))
        }
        .sortedBy { it.workload.name }
    val zones = zonesDown(nodes)
    val notReady =
      nodes.filterNot { it.isReady || it.joiningSince(now) != null }.sortedBy { it.metadata.name }.map { n -> AttentionItem.NodeNotReady(n, zone = n.metadata.labels[Fleet.ZONE]?.takeIf { it in zones }) }
    val down = notReady.mapTo(HashSet()) { it.node.metadata.name }
    val mute = notReady.filter { it.node.isSilent }.mapTo(HashSet()) { it.node.metadata.name }
    // What the machines down hold is told on them, their one cause. A kubelet that still answers
    // may fail to start a pod, but one that does not stop or is not ready there has a cause of its own.
    val (held, stuck) =
      (stuckStarting(pods, now, warnings, removalOf, lostOf, onlyOn) + notReady(pods, now, warnings, removalOf, lostOf, onlyOn) + stuckDeletions(pods, now, removalOf, lostOf)).partition { it.lost.isNotEmpty() && (if (it is AttentionItem.StuckStarting) down else mute).containsAll(it.lost) }
    val machinesDown = notReady.map { m -> m.copy(held = held.filter { m.node.metadata.name in it.lost }.map { HeldPods(it.workload, it.pods, it is AttentionItem.StuckDeletion && it.workload.kind == "StatefulSet") }) }
    // Of a machine down, the problems are told on its own item; one its autoscaler takes away is dealt with.
    val problems = nodes.filter { n -> n.isReady && IntegrationModules.removing(n.spec.taints.map { it.key }) == null }.associate { it.metadata.name to it.problems(now) }.filterValues { it.isNotEmpty() }
    val pressure = nodes.filter { it.pressures.isNotEmpty() || it.metadata.name in problems }.sortedBy { it.metadata.name }.map { n ->
      val others = problems[n.metadata.name].orEmpty()
      AttentionItem.NodePressure(
        n.metadata.name,
        n.pressures.sorted(),
        waiting = unschedulable.sumOf { waitingFor(n.pressures, it.pods) },
        problems = others.map { it.told }.sorted(),
        said = others.firstNotNullOfOrNull { it.message },
      )
    }
    // A long cordon is a reminder: a node already listed for something worse is not listed twice.
    val cordoned =
      nodes
        .filter { it.isReady && it.pressures.isEmpty() && it.metadata.name !in problems }
        .mapNotNull { n -> n.cordonedSince?.takeIf { Duration.between(it, now) > CORDON_GRACE }?.let { AttentionItem.NodeCordoned(n.metadata.name, it.toString()) } }
        .sortedBy { it.node }
    val closed =
      nodes
        .filter { it.pressures.isEmpty() && it.metadata.name !in problems }
        .mapNotNull { n -> n.leftClosed(now)?.let { AttentionItem.NodeClosed(n.metadata.name, it.taint, it.since.toString()) } }
        .sortedBy { it.node }
    // Each run of a CronJob is refused as the one before it.
    val shortOfPods =
      shortWorkloads(replicas, pods, workloadWarnings, now).distinctBy { item ->
        val workload = (item as AttentionItem.ShortWorkload).workload
        cronJobOf(workload)?.let { WorkloadRef("CronJob", workload.namespace, it) } ?: workload
      }
    return failing + failedJobItems + failingCronJobs + machinesDown + pressure + unschedulable + shortOfPods + stuck + closed + cordoned + Evictions.again(pods, now) + RepeatedFailures.of(pods, now).filter { it.workload !in told }
  }

  /**
   * How many of [pods], unschedulable and of one workload, the scheduler kept off a node for one of
   * [pressures]. Only [DETAILED] pods are read whole: one without a message waits for what the first one read does.
   */
  private fun waitingFor(pressures: List<String>, pods: List<KubePod>): Int {
    val first = pods.firstNotNullOfOrNull { it.unschedulableMessage } ?: return 0
    return pods.count { pod -> pressures.any { Scheduling.waitsFor(pod.unschedulableMessage ?: first, it) } }
  }

  /**
   * The workloads of [counts] short of available pods, or of pods of their last template, while none of their [pods] is in trouble
   * (failing, waiting, not ready, asked to go): such a pod has an item of its own, now or past
   * its grace, that tells why. One item per workload, the broken first, then the oldest. What
   * keeps it short must be said: a Deployment says it in its conditions, its ReplicaSet failing
   * to create pods (ReplicaFailure) for over [SHORT_GRACE] or its rollout past its deadline
   * (ProgressDeadlineExceeded, a grace of its own); a StatefulSet, a DaemonSet or a ReplicaSet
   * of its own in its last warning event ([warnings]), as does a Job whose pods are refused, begun over [SHORT_GRACE] ago and seen within [WARNING_STALE].
   * Short with nothing said is a rollout or a scale-up under way, and is not listed.
   */
  fun shortWorkloads(counts: List<ReplicaCount>, pods: List<KubePod>, warnings: Map<WorkloadRef, WorkloadWarning>, now: Instant): List<AttentionItem> {
    if (counts.none { it.wants }) return emptyList()
    // The pods of a Job come and go: one that runs says that they are not refused.
    val blamed = blamed(pods) + pods.filter { it.status.phase == "Running" && it.workload.kind == "Job" }.map { it.workload }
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
      (pod.status.phase == "Running" && pod.unready)

  /** The zones of [AttentionGroups.ZONE_MIN] nodes or more, all silent, while a node of another one is ready. A kubelet that answers has a trouble of its own. */
  private fun zonesDown(nodes: List<KubeNode>): Set<String> {
    if (nodes.none { it.isReady }) return emptySet()
    return nodes.groupBy { it.metadata.labels[Fleet.ZONE].orEmpty() }.filter { (zone, members) -> zone.isNotEmpty() && members.size >= AttentionGroups.ZONE_MIN && members.all { it.isSilent } }.keys
  }

  /** The running pods not ready past [NOT_READY_GRACE], by workload, the longest first. */
  private fun notReady(pods: List<KubePod>, now: Instant, warnings: Map<Pair<String, String>, String>, removalOf: (List<KubePod>) -> NodeRemoval?, lostOf: (List<KubePod>) -> List<String>, onlyOn: (List<KubePod>) -> String?): List<AttentionItem.OfPods> {
    val limit = now.minus(NOT_READY_GRACE)
    return pods
      .mapNotNull { p -> p.notReadySince?.takeIf { it < limit }?.let { p to it } }
      .groupBy { it.first.workload }
      .map { (workload, group) ->
        val sorted = group.sortedBy { it.second }
        val held = sorted.map { it.first }
        fun warned(pod: KubePod) = warnings[pod.metadata.namespace.orEmpty() to pod.metadata.name]
        // The gate and the warning are those of one pod: the longest out of which something is known.
        val known = held.firstOrNull { it.closedGate != null || warned(it) != null }
        AttentionItem.NotReadyWorkload(workload, held.map { it.metadata.name }, sorted.first().second.toString(), known?.let(::warned), removalOf(held), lostOf(held), onlyOn(held), known?.closedGate)
      }
      .sortedBy { it.since }
  }

  /** The pods on a node past [STARTING_GRACE] that have not started, by workload, the longest waiting first. */
  private fun stuckStarting(pods: List<KubePod>, now: Instant, warnings: Map<Pair<String, String>, String>, removalOf: (List<KubePod>) -> NodeRemoval?, lostOf: (List<KubePod>) -> List<String>, onlyOn: (List<KubePod>) -> String?): List<AttentionItem.OfPods> {
    val limit = now.minus(STARTING_GRACE)
    return pods
      .mapNotNull { p -> p.starting?.let { reason -> p.startedAt?.takeIf { it < limit }?.let { Triple(p, reason, it) } } }
      .groupBy { it.first.workload }
      .map { (workload, stuck) ->
        val sorted = stuck.sortedBy { it.third }
        val warning = sorted.firstNotNullOfOrNull { (p, _, _) -> warnings[p.metadata.namespace.orEmpty() to p.metadata.name] }
        AttentionItem.StuckStarting(workload, sorted.first().second, sorted.map { it.first.metadata.name }, sorted.first().third.toString(), warning, removalOf(sorted.map { it.first }), lostOf(sorted.map { it.first }), onlyOn(sorted.map { it.first }))
      }
      .sortedBy { it.since }
  }

  /** The pods stuck terminating ([PodDeletion.stuck]), by workload, the longest terminating first. */
  private fun stuckDeletions(pods: List<KubePod>, now: Instant, removalOf: (List<KubePod>) -> NodeRemoval?, lostOf: (List<KubePod>) -> List<String>): List<AttentionItem.OfPods> {
    return pods
      .mapNotNull { p -> PodDeletion.asked(p)?.takeIf { PodDeletion.stuck(p, now) }?.let { p to it } }
      .groupBy { it.first.workload }
      .map { (workload, stuck) -> AttentionItem.StuckDeletion(workload, stuck.sortedBy { it.second }.map { it.first.metadata.name }, stuck.minOf { it.second }.toString(), removalOf(stuck.map { it.first }), lostOf(stuck.map { it.first })) }
      .sortedBy { it.since }
  }

  /** [claims] with the last warning about each ([EventFold.lastClaimWarnings]); a class the cluster does not have says why by itself. */
  fun warned(claims: List<AttentionItem>, warnings: Map<Pair<String, String>, String>): List<AttentionItem> =
    claims.map { c -> if (c is AttentionItem.PendingClaim && !c.classMissing) c.copy(warning = warnings[c.namespace to c.name]) else c }

  /**
   * The claims of [claims] that lost their volume, then those being deleted for over
   * [LEAVING_GRACE], then those Pending for over [CLAIM_GRACE] that nothing will bind as things
   * are, the oldest first. A claim of a class that binds at the
   * first consumer is waiting as planned until a pod that mounts it is scheduled (the scheduler
   * then names the node on the claim).
   * With [classes] null (they could not be read) only such a claim with its node named is listed.
   */
  fun claims(claims: List<Claim>, classes: List<StorageClass>?, now: Instant): List<AttentionItem> {
    val limit = now.minus(CLAIM_GRACE)
    val byName = classes?.associateBy { it.metadata.name }
    val lost = claims.filter { it.status.phase == "Lost" }.map { AttentionItem.LostClaim(it.metadata.namespace, it.metadata.name) }
    val leaving =
      claims
        .mapNotNull { c ->
          val since = c.metadata.deletionTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }?.takeIf { it < now.minus(LEAVING_GRACE) }
          if (since == null || c.status.phase == "Lost") null else since to AttentionItem.LeavingClaim(c.metadata.namespace, c.metadata.name, since.toString(), c.metadata.finalizers)
        }
        .sortedBy { it.first }
        .map { it.second }
    return lost + leaving + claims
      .mapNotNull { c ->
        if (c.status.phase != "Pending" || c.metadata.deletionTimestamp != null) return@mapNotNull null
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

  /**
   * The machines of [use], read at [now], whose disk is nearly full, and those under DiskPressure
   * whatever it holds: [listed] tells it on the item of that pressure.
   */
  fun disks(use: VolumeUse, now: Instant): List<AttentionItem> =
    use.disks.entries.sortedBy { it.key }.mapNotNull { (node, disks) -> disks.toldAt(now)?.let { AttentionItem.NodePressure(node, emptyList(), disk = it) } }

  /** [items] with the disk of a machine ([disks]) on the item of its pressure; one whose pressure is over stays only while the disk is nearly full. */
  private fun withDisks(items: List<AttentionItem>): List<AttentionItem> {
    val (alone, pressures) = items.filterIsInstance<AttentionItem.NodePressure>().partition { it.onlyDisk }
    if (alone.isEmpty()) return items
    val disks = alone.associate { it.node to it.disk }
    val pressed = pressures.mapTo(HashSet()) { it.node }
    return items.mapNotNull { item ->
      when {
        item !is AttentionItem.NodePressure -> item
        !item.onlyDisk -> item.copy(disk = disks[item.node])
        else -> item.takeIf { it.node !in pressed && it.disk?.nearlyFull == true }
      }
    }
  }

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
      .map { (name, of) -> AttentionItem.Alert(name, of.map { AlertInstance(it.fingerprint, it.summary, subjectOf(it), it.machine, it.startsAt) }) }
      .sortedBy { it.name }

  /** The object [alert] names, as an item names the one it is about. */
  private fun subjectOf(alert: AmAlert): Subject? = AlertObjects.keyOf(alert)?.let { Subject(it.kind, it.namespace.orEmpty(), it.name) }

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
        is AttentionItem.EvictedAgain -> subjects(workload, emptyList())
        is AttentionItem.RestartsAgain -> subjects(workload, pods)
        is AttentionItem.FailedJob -> listOf(Subject("Job", namespace, name))
        is AttentionItem.FailingCronJob -> listOf(Subject("CronJob", namespace, name))
        is AttentionItem.MissedRuns -> listOf(Subject("CronJob", namespace, name))
        is AttentionItem.EndlessRuns -> listOf(Subject("CronJob", namespace, name))
        is AttentionItem.NodeNotReady -> listOf(Subject("Node", "", node.metadata.name)) + held.flatMap { subjects(it.workload, it.pods) }
        is AttentionItem.NodePressure -> listOf(Subject("Node", "", node))
        is AttentionItem.NodeCordoned -> listOf(Subject("Node", "", node))
        is AttentionItem.NodeClosed -> listOf(Subject("Node", "", node))
        is TalosItem -> listOfNotNull(machine?.let { Subject("Node", "", it) })
        is AttentionItem.PendingClaim -> listOf(Subject("PersistentVolumeClaim", namespace, name))
        is AttentionItem.WaitingRequest -> listOfNotNull(SigningRequests.node(requester)?.let { Subject("Node", "", it) })
        is AttentionItem.NoAddress -> listOf(Subject("Service", namespace, name))
        is AttentionItem.NotReadyObject -> listOf(Subject(kind, namespace, name))
        is AttentionItem.StuckAutoscaler -> listOf(Subject("HorizontalPodAutoscaler", namespace, name))
        is AttentionItem.LostClaim -> listOf(Subject("PersistentVolumeClaim", namespace, name))
        is AttentionItem.LeavingClaim -> listOf(Subject("PersistentVolumeClaim", namespace, name))
        is AttentionItem.VolumeLeft -> listOf(Subject("PersistentVolume", "", name))
        is AttentionItem.VolumeFilling -> listOf(Subject("PersistentVolumeClaim", namespace, name))
        is AttentionItem.OfModule -> about + standsFor + Subject(kind, namespace, name)
        else -> emptyList()
      }

  private fun subjects(workload: WorkloadRef, pods: List<String>): List<Subject> =
    listOf(Subject(workload.kind, workload.namespace, workload.name)) + pods.map { Subject("Pod", workload.namespace, it) }

  /** The items of Now: [core] then [parts] in their order, Talos services and disks told on their node, what waits for pods only while some wait, worst first, the worst alone of two with one [ItemId]. A part of the control plane that stopped leads, then a DNS that is down: the rest may only fail after it. */
  fun listed(core: List<AttentionItem>, vararg parts: List<AttentionItem>): List<AttentionItem> = withWaiting(withDisks(TalosItems.fold(core + parts.flatMap { it }))).sortedWith(compareBy({ it.severity }, { it !is AttentionItem.NoControl }, { it !is AttentionItem.NoDns })).distinctBy { it.id }

  /**
   * [items] with each one that stands only while pods wait for a node counting them, and left out
   * when none does: a node pool at its limits with nothing waiting is working as planned.
   */
  fun withWaiting(items: List<AttentionItem>): List<AttentionItem> {
    if (items.none { it is AttentionItem.OfModule && it.waits != null }) return items
    val waiting = items.filterIsInstance<AttentionItem.Unschedulable>().sumOf { it.pods.size }
    return items.mapNotNull { if (it is AttentionItem.OfModule && it.waits != null) it.takeIf { waiting > 0 }?.copy(waits = waiting) else it }
  }

  /**
   * The pods of [lines] worth reading whole, at most [DETAILED]: the failing and unschedulable
   * ones (container names, the scheduler's message), then the running ones not ready, whose
   * table line carries no time. Their workload is told by that time alone, so [NOT_READY_KEPT]
   * places are theirs whatever fails; and one pod of each workload goes before a second of any.
   * Last those that failed without a word of why on their line, which may be [KubePod.lost], then
   * those that may fail now and then ([RepeatedFailures.suspected]).
   */
  fun troubled(lines: List<KubePod>, jobsOver: Set<Pair<String, String>> = emptySet()): List<KubePod> {
    val failing = eachWorkloadFirst(lines.filter { (it.problem != null || it.isUnschedulable) && !ofJobOver(it, jobsOver) })
    val notReady = eachWorkloadFirst(lines.filter { it.problem == null && it.status.phase == "Running" && it.unready })
    val first = failing.take(DETAILED - minOf(notReady.size, NOT_READY_KEPT))
    val told = first + notReady.take(DETAILED - first.size)
    val all = told + lines.filter { it.problem == null && it.status.phase == "Failed" && it.metadata.ownerReferences.isEmpty() }.take(DETAILED - told.size)
    val read = all.toSet()
    return all + eachWorkloadFirst(lines.filter { RepeatedFailures.suspected(it) && it !in read }).take(DETAILED - all.size)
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
   * [lines] with, for each running pod still not ready, since when it was not and by which gate when it was [read]
   * whole before: the line does not say, and its workload would leave Now until it is read again.
   * So does a pod that was [KubePod.lost], which stays so, and one that fails now and then
   * ([RepeatedFailures.spaced] at [now]) until its line counts one more restart, or says that it is not ready or asked to go.
   */
  fun withTimesOf(lines: List<KubePod>, read: List<KubePod>, now: Instant = Instant.now()): List<KubePod> {
    val lost = read.filter { it.metadata.uid.isNotEmpty() && it.lost }.associate { it.metadata.uid to it.status }
    val since = read.filter { it.metadata.uid.isNotEmpty() && it.notReadySince != null }.associateBy { it.metadata.uid }
    val again = read.filter { it.metadata.uid.isNotEmpty() && RepeatedFailures.spaced(it, now) }.associateBy { it.metadata.uid }
    if (since.isEmpty() && lost.isEmpty() && again.isEmpty()) return lines
    return lines.map { line ->
      again[line.metadata.uid]?.takeIf { it.restarts == line.restarts && line.metadata.deletionTimestamp == null && line.status.phase == "Running" && !line.unready }?.let { return@map it }
      lost[line.metadata.uid]?.let { return@map line.copy(status = it) }
      val whole = since[line.metadata.uid]?.takeIf { line.status.phase == "Running" && line.problem == null && line.unready } ?: return@map line
      val gates = whole.spec.readinessGates
      val kept = whole.status.conditions.filter { c -> c.type == "Ready" || gates.any { it.conditionType == c.type } }
      line.copy(spec = line.spec.copy(readinessGates = gates), status = line.status.copy(conditions = line.status.conditions.filter { it.type != "Ready" } + kept))
    }
  }

  /**
   * [lines] with each pod read whole in [whole] (by name and namespace) in the place of its
   * line. A line that tells a failure stands when the whole pod tells none: a crash loop read
   * while its container runs for a moment is still a crash loop, as its line worked out.
   * Unless it was replaced since: then it is no trouble. Or unless it ran for long before that
   * restart: at [now] it fails now and then, which is another item ([RepeatedFailures]).
   */
  fun withDetails(lines: List<KubePod>, whole: Map<Pair<String, String?>, KubePod>, now: Instant = Instant.now()): List<KubePod> =
    lines.map { line -> whole[line.metadata.name to line.metadata.namespace]?.takeIf { it.problem != null || line.problem == null || it.replaced || RepeatedFailures.spaced(it, now) } ?: line }

  /** When a failing pod last stopped, or when it started where the pod does not say. */
  private fun failedAt(pod: KubePod): Instant? =
    (pod.status.containerStatuses + pod.status.initContainerStatuses).mapNotNull { c -> c.state.terminated?.finishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() } }.maxOrNull() ?: pod.startedAt

  /** The [end] of the kubeconfig's client certificate or token as an item at [now] (seconds) when it is in its last days or over; none otherwise. */
  fun kubeconfigCertificate(end: CertificateEnd?, now: Long): List<AttentionItem> =
    when (end?.left(now)) {
      null,
      CertificateEnd.Left.Fine -> emptyList()
      CertificateEnd.Left.Over -> listOf(AttentionItem.KubeconfigCertificate(end.expires, ended = true, token = end.token))
      is CertificateEnd.Left.Soon -> listOf(AttentionItem.KubeconfigCertificate(end.expires, ended = false, token = end.token))
    }

  /** The namespace and the name of [obj]. */
  internal fun named(obj: JsonObject): Pair<String, String> {
    val meta = obj["metadata"] as? JsonObject
    fun field(key: String) = (meta?.get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    return field("namespace") to field("name")
  }

  /** The [items] in [trouble] with their namespace and name, the failing ones first. */
  internal fun troubled(items: List<JsonObject>, trouble: (JsonObject) -> Trouble?): List<Triple<String, String, Trouble>> =
    items
      .mapNotNull { o ->
        val (namespace, name) = named(o)
        trouble(o)?.let { Triple(namespace, name, it) }
      }
      .sortedWith(compareBy({ !it.third.failing }, { it.first }, { it.second }))
}
