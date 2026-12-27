package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/** What the page of a pod says is wrong, under its headline. */
object PodTrouble {

  /**
   * The reason a container of [pod] fails. Of a pod that was [stopped], what was said of it: how
   * its containers ended then says nothing. A pod with nothing failing
   * that does not start or is not ready says why no node takes it ([Scheduling]), what holds it
   * before any is looked for ([gated]), the readiness gate that is not met ([gate]) or in its last
   * warning among [events], the events about it. A pod asked to go has none: its headline says
   * so ([PodDeletion.said]), as that of one that was replaced does ([ending]).
   */
  fun of(pod: KubePod, events: Collection<KubeEvent>): Txt? {
    if (pod.metadata.deletionTimestamp != null || pod.replaced) return null
    if (stopped(pod) != null) return raw(pod.status.message?.trim()?.ifEmpty { null } ?: pod.status.reason.orEmpty())
    return (pod.problem ?: pod.status.reason)?.let(::raw) ?: waitingFor(pod, events)
  }

  /**
   * What is wrong with a workload whose pod fails for [reason], in Lookout's words: a crash loop
   * reads CrashLoopBackOff, Error or OOMKilled from one poll to the next, and is one state here.
   */
  fun words(reason: String?, restarts: Int): Txt =
    when (reason?.let(Reason::ofFailure)) {
      Reason.IMAGE -> txt(R.string.now_failing_image)
      Reason.CONFIG -> txt(R.string.now_failing_config)
      Reason.EVICTED -> txt(R.string.now_failing_evicted)
      Reason.SHUTDOWN -> txt(R.string.now_failing_shutdown)
      else -> txt(if (restarts > 0 || reason == "CrashLoopBackOff") R.string.now_failing_crash else R.string.now_failing_crashed)
    }

  /**
   * What to read first of [pod], which fails: that it was killed for memory, else the probe or the hook the kubelet
   * stopped it for ([stop], from [KubeletStops]), else the line of the [log] that says why it crashed, else what was said of it. Of a container that cannot start,
   * what the kubelet says, in words for an image it cannot pull: how it ended and a log it has are of a run before.
   * Of one it evicted, what the node was short of. [logins] is what [PodFailure.of] takes.
   */
  fun cause(pod: KubePod, log: String?, logins: PullLogins? = null, stop: Txt? = null): Txt? {
    val failure = PodFailure.of(pod, logins)
    if (!ranAndFailed(pod)) return failure.image ?: failure.said?.let(::raw)
    return because(failure, log, stop)
  }

  /** What to read first of [run]: what the kubelet stopped it for ([stop]), else the line of its [log] that says why it crashed, else what was said of it. */
  fun cause(run: CrashedRun, log: String?, stop: Txt?): Txt? = because(PodFailure.of(run.pod, container = run.container), log, stop)

  private fun because(failure: PodFailure, log: String?, stop: Txt?): Txt? = failure.memory ?: stop ?: log?.let(::logged) ?: failure.said?.let(::raw)

  /** The [line] of a log that says why its container stopped, after what it means when the system could not run the program at all; a refusal of the API server in a few words. */
  fun logged(line: String): Txt = if (EXEC_FORMAT in line) txt(R.string.pod_exec_format, line) else ApiRefusal.words(line) ?: raw(line)

  private const val EXEC_FORMAT = "exec format error"

  /** How a [run] of a container ended, and after how long: "Exit 1 after 3 s", "Exit 139 (segmentation fault) after 3 s". */
  fun ended(run: EndedRun): Txt {
    val end = (if (run.reason == CUT_OFF) txt(R.string.now_failing_cut) else run.reason?.let(::raw)) ?: ExitCode.words(run.exitCode)?.let { txt(R.string.now_failing_exit_words, run.exitCode, it) } ?: txt(R.string.now_failing_exit, run.exitCode)
    return run.lasted?.let { txt(R.string.now_failing_after, end, ObjectFacts.age(it)) } ?: end
  }

  /** The reason containerd gives a container it finds gone as it starts: its machine went down, or its runtime. */
  private const val CUT_OFF = "Unknown"

  /** How the [run] of a container before the current one ended, and when. */
  fun lastRun(run: StateTerminated, now: Instant): Txt {
    // A run the kubelet lost track of is dated 1970.
    val ended = instant(run.finishedAt)?.takeIf { it.isAfter(Instant.EPOCH) }?.let { ObjectFacts.ago(it, now) }
    if (run.reason == CUT_OFF) return ended?.let { txt(R.string.object_last_cut_at, it) } ?: txt(R.string.object_last_cut)
    val reason = run.reason ?: if (run.failed) "Error" else "Completed"
    // A reason of its own (OOMKilled) says more than what the code means.
    val words = ExitCode.words(run.exitCode)?.takeIf { reason == "Error" }
    val how = if (words == null) txt(R.string.object_exit, reason, run.exitCode) else txt(R.string.object_exit_words, reason, run.exitCode, words)
    return ended?.let { txt(R.string.object_last_exit_at, it, how) } ?: txt(R.string.object_last_exit, how)
  }

  /** Whether a container of [pod] ran and failed for a reason that its log tells. */
  fun logTells(pod: KubePod): Boolean = ranAndFailed(pod) && PodFailure.of(pod).let { it.hasLog && it.memory == null }

  private fun ranAndFailed(pod: KubePod): Boolean = pod.problem?.let(Reason::ofFailure) == Reason.CRASH

  /** What stopped [pod] for good from outside its containers (an eviction, its deadline, a node that refuses it), in a few words; null when nothing did. */
  fun stopped(pod: KubePod): Txt? {
    val reason = pod.status.reason?.ifEmpty { null }?.takeIf { pod.status.phase == "Failed" } ?: return null
    return when {
      pod.status.message.orEmpty().contains("node shutdown", ignoreCase = true) -> txt(R.string.pod_ended_shutdown)
      reason == KubePod.EVICTED -> txt(R.string.pod_ended_evicted)
      reason == "DeadlineExceeded" -> txt(R.string.pod_ended_deadline)
      reason.startsWith("OutOf") || reason in REFUSED -> txt(R.string.pod_ended_refused)
      else -> raw(reason)
    }
  }

  /** What the kubelet says of a pod it does not take, beside `OutOfcpu` and its likes. */
  private val REFUSED = setOf("UnexpectedAdmissionError", "NodeAffinity", "NodePorts", "TopologyAffinityError")

  /** Why a pod that was [KubePod.replaced] ended, in a few words. */
  fun ending(pod: KubePod): Txt =
    when {
      pod.status.message.orEmpty().contains("node shutdown", ignoreCase = true) -> txt(R.string.pod_ended_shutdown)
      pod.status.reason == KubePod.EVICTED -> txt(R.string.pod_ended_evicted)
      else -> txt(R.string.pod_ended)
    }

  /**
   * The init container that one of [pods] has waited on for over [Attention.STARTING_GRACE], and for how long: it
   * runs without an error, and nothing after it starts until it ends. Null when none does; a sidecar is not one, it never ends.
   */
  fun atInit(pods: List<KubePod>, now: Instant): Txt? =
    pods.firstNotNullOfOrNull { pod ->
      val sidecars = pod.spec.sidecars
      pod.status.initContainerStatuses.filter { it.name !in sidecars }.firstNotNullOfOrNull { c ->
        val ran = c.state.running?.startedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }?.let { Duration.between(it, now) }
        ran?.takeIf { it > Attention.STARTING_GRACE }?.let { txt(R.string.pod_at_init, c.name, ObjectFacts.age(it)) }
      }
    }

  /** A readiness gate that keeps a pod out of its Services, with what is said of it ("Health checks failed with these codes: [503]"). */
  fun gate(closed: ClosedGate): Txt = closed.says?.let { txt(R.string.pod_gate_says, closed.type, it) } ?: txt(R.string.pod_gate_closed, closed.type)

  /** What holds [pod] before the scheduler looks for a node; null when nothing does. */
  fun gated(pod: KubePod): Txt? = pod.gates.takeIf { it.isNotEmpty() }?.let { txt(R.string.pod_gated, it.joinToString()) }

  /** Why no node takes [pod], and the one that pods of a lower priority leave for it, when Kubernetes does that; null when nodes are not what it lacks. */
  fun noNode(pod: KubePod): Txt? {
    if (!pod.isUnschedulable) return null
    val room = pod.status.nominatedNodeName?.ifEmpty { null }?.let { txt(R.string.pod_room_made, it) }
    return joined("\n", pod.unschedulableMessage?.let { refused(it, asked(pod)) }, room)
  }

  /** The rules of [pod] that the scheduler left nodes out for, a line each: the nodes it asks for, the pods it keeps from or stays by, its spread, the ports it takes. */
  fun asked(pod: KubePod): Txt? {
    val message = pod.unschedulableMessage ?: return null
    val nodes = if (Scheduling.asksOthers(message)) NodeFit.asked(pod.spec.nodeSelector, pod.spec.affinity)?.let { txt(R.string.pod_asks_node, it) } else null
    val rules =
      listOfNotNull(nodes) +
        (if (Scheduling.keepsApart(message)) PodPlacement.apart(pod.spec.affinity, pod.metadata.labels) else emptyList()) +
        (if (Scheduling.staysBeside(message)) PodPlacement.beside(pod.spec.affinity) else emptyList()) +
        (if (Scheduling.spreads(message)) PodPlacement.spread(pod.spec.topologySpreadConstraints) else emptyList()) +
        listOfNotNull(if (Scheduling.lacksPort(message)) HostPorts.asked(pod)?.let { txt(R.string.pod_asks_port, it) } else null)
    return if (rules.isEmpty()) null else rules.joined("\n")
  }

  /** What the scheduler wrote in [message], then what the pod [asked] for. */
  fun refused(message: String, asked: Txt?): Txt = listOfNotNull(Scheduling.said(message), asked).joined("\n")

  private fun waitingFor(pod: KubePod, events: Collection<KubeEvent>): Txt? {
    gated(pod)?.let { return it }
    if (pod.isUnschedulable) return noNode(pod)
    pod.closedGate?.let { return gate(it) }
    if (pod.starting == null && pod.notReadySince == null) return null
    // A warning from before the pod got its node (FailedScheduling) is over once it has one.
    val scheduled = pod.status.conditions.firstOrNull { it.type == "PodScheduled" && it.status == "True" }?.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val since = if (scheduled == null) events else events.filter { it.lastSeen?.isBefore(scheduled) != true }
    return EventFold.lastPodWarnings(since)[pod.metadata.namespace.orEmpty() to pod.metadata.name]?.let(::raw)
  }
}
