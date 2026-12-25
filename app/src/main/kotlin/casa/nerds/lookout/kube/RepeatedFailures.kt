package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/** The run of [container] of [pod] before the current one, which failed: its log tells why. */
data class CrashedRun(val pod: KubePod, val container: String)

/**
 * The containers that fail every few minutes or hours and run between two failures: a memory that
 * leaks up to its limit, a probe that ends by failing. The kubelet starts them again at once, so
 * their pod reads Running nearly all the time, and is no crash loop.
 */
object RepeatedFailures {
  /** Restarts of one container from which they are no accident. */
  const val TIMES = 3

  /** A container that runs longer than this between two failures is not told, nor is one that has not failed for that long. */
  val WINDOW: Duration = Duration.ofHours(12)

  /** After a run this long the kubelet forgets the failures before it: what fails later starts again at once, with no crash loop. */
  private val RESET: Duration = Duration.ofMinutes(10)

  /** A container that failed again: when its last run [ended], and how long it had [ran]. */
  private data class Failure(val status: ContainerStatus, val ended: Instant, val ran: Duration)

  /** Whether the line of [pod] in the pod table says enough to read it whole: it runs, and restarted [TIMES] or more, the last time within [WINDOW] ([PodSummary.asPod]). */
  fun suspected(pod: KubePod): Boolean =
    pod.status.phase == "Running" && pod.problem == null && pod.metadata.deletionTimestamp == null && pod.status.containerStatuses.any { it.restartCount >= TIMES && it.lastState.terminated != null }

  /** Whether [pod], read whole, fails now and then rather than in a loop at [now]: its line reads as one for a while after each restart. No container of it may be in one. */
  fun spaced(pod: KubePod, now: Instant): Boolean = failures(pod).isNotEmpty() && statuses(pod).none { inLoop(it, now) }

  /** The workloads of [pods] that keep failing at [now], the last to fail first. One that has run for twice as long as it did before is taken for mended. */
  fun of(pods: List<KubePod>, now: Instant): List<AttentionItem.RestartsAgain> =
    pods
      .mapNotNull { pod -> failures(pod).filter { goesOn(it, now) }.maxByOrNull { it.ended }?.let { pod to it } }
      .groupBy { (pod, _) -> pod.workload }
      .map { (workload, failed) ->
        val (pod, last) = failed.maxBy { (_, failure) -> failure.ended }
        AttentionItem.RestartsAgain(workload, failed.map { it.first.metadata.name }, failed.sumOf { it.second.status.restartCount }, last.ended.toString(), why(pod, last))
      }
      .sortedByDescending { it.last }

  /** How many times it restarted and since when the last time, then how the run before ended. */
  fun said(item: AttentionItem.RestartsAgain, now: Instant): Txt =
    listOf(plural(R.plurals.restarts_again, item.restarts, item.restarts, ObjectFacts.age(Duration.between(Instant.parse(item.last), now))), item.why).joined("\n")

  /** The container whose last failure at [now], the latest of [pods], was a kill for memory; null when it failed for something else. */
  fun killed(pods: List<KubePod>, now: Instant): String? = latest(pods, now)?.let { (pod, failure) -> PodFailure.of(pod, container = failure.status.name).killed }

  /** The last run that failed at [now], the latest of [pods]; null when it was killed for memory, which no log says. */
  fun crashed(pods: List<KubePod>, now: Instant): CrashedRun? =
    latest(pods, now)?.let { (pod, failure) -> CrashedRun(pod, failure.status.name).takeIf { PodFailure.of(pod, container = it.container).memory == null } }

  private fun latest(pods: List<KubePod>, now: Instant): Pair<KubePod, Failure>? =
    pods.flatMap { pod -> failures(pod).filter { goesOn(it, now) }.map { pod to it } }.maxByOrNull { (_, failure) -> failure.ended }

  private fun goesOn(failure: Failure, now: Instant): Boolean = Duration.between(failure.ended, now).let { it <= WINDOW && it <= failure.ran.multipliedBy(2) }

  private fun failures(pod: KubePod): List<Failure> {
    if (pod.status.phase != "Running" || pod.problem != null || pod.metadata.deletionTimestamp != null) return emptyList()
    val made = pod.startedAt ?: return emptyList()
    return statuses(pod).mapNotNull { status -> last(status)?.takeIf { status.state.running != null && it.ran in RESET..WINDOW && again(it, Duration.between(made, it.ended)) } }
  }

  /**
   * Whether [failure] is one of many, of a pod that had [lived] until then. The restarts count its whole life, and only the
   * last run is known: a single failure of an app that had waited for its database at its start ran for most of that life,
   * and three over months are accidents.
   */
  private fun again(failure: Failure, lived: Duration): Boolean = failure.ran.multipliedBy(2) <= lived && lived.dividedBy(failure.status.restartCount.toLong()) <= WINDOW

  private fun inLoop(status: ContainerStatus, now: Instant): Boolean = last(status)?.let { it.ran < RESET && Duration.between(it.ended, now) < RESET } == true

  /** How the run before of a container that restarted [TIMES] or more failed. One its machine stopped as it went down did not. */
  private fun last(status: ContainerStatus): Failure? {
    val before = status.lastState.terminated?.takeIf { it.failed && it.reason !in LOST && status.restartCount >= TIMES } ?: return null
    val started = instant(before.startedAt) ?: return null
    val ended = instant(before.finishedAt) ?: return null
    return Failure(status, ended, Duration.between(started, ended))
  }

  private fun statuses(pod: KubePod): List<ContainerStatus> = pod.status.containerStatuses + pod.status.initContainerStatuses

  /** What containerd and the kubelet say of a container whose end they did not see. */
  private val LOST = setOf("Unknown", "ContainerStatusUnknown")

  private fun why(pod: KubePod, failure: Failure): Txt {
    val said = PodFailure.of(pod, container = failure.status.name)
    val ran = txt(R.string.now_failing_ran, ObjectFacts.age(failure.ran))
    return said.memory?.let { listOf(it, ran).joined(" · ") } ?: said.run?.let(PodTrouble::ended) ?: ran
  }

  private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }
}
