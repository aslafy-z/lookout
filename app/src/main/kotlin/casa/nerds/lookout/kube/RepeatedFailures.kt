package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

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

  /** Whether [pod], read whole, fails now and then rather than in a loop: its line reads as one for a while after each restart. */
  fun spaced(pod: KubePod): Boolean = failures(pod).isNotEmpty()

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
  fun killed(pods: List<KubePod>, now: Instant): String? =
    pods.flatMap { pod -> failures(pod).filter { goesOn(it, now) }.map { pod to it } }.maxByOrNull { (_, failure) -> failure.ended }?.let { (pod, failure) -> PodFailure.of(pod, container = failure.status.name).killed }

  private fun goesOn(failure: Failure, now: Instant): Boolean = Duration.between(failure.ended, now).let { it <= WINDOW && it <= failure.ran.multipliedBy(2) }

  private fun failures(pod: KubePod): List<Failure> {
    if (pod.status.phase != "Running" || pod.problem != null || pod.metadata.deletionTimestamp != null) return emptyList()
    return (pod.status.containerStatuses + pod.status.initContainerStatuses).mapNotNull { status ->
      val before = status.lastState.terminated?.takeIf { it.failed && status.restartCount >= TIMES && status.state.running != null } ?: return@mapNotNull null
      val started = instant(before.startedAt) ?: return@mapNotNull null
      val ended = instant(before.finishedAt) ?: return@mapNotNull null
      Failure(status, ended, Duration.between(started, ended)).takeIf { it.ran in RESET..WINDOW }
    }
  }

  private fun why(pod: KubePod, failure: Failure): Txt {
    val said = PodFailure.of(pod, container = failure.status.name)
    val ran = txt(R.string.now_failing_ran, ObjectFacts.age(failure.ran))
    return said.memory?.let { listOf(it, ran).joined(" · ") } ?: said.run?.let(PodTrouble::ended) ?: ran
  }

  private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }
}
