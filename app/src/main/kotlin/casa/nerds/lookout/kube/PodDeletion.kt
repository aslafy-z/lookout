package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/**
 * A pod asked to go, as Now lists it and as its page says it: one rule for both. Its deletion
 * timestamp is the end of its grace period, so the request was that long before it.
 */
object PodDeletion {

  /** The end of [pod]'s grace period; null for a pod not asked to go. */
  fun ends(pod: KubePod): Instant? = pod.metadata.deletionTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** When [pod] was asked to go; null for a pod not asked to go. */
  fun asked(pod: KubePod): Instant? = ends(pod)?.minusSeconds(pod.metadata.deletionGracePeriodSeconds ?: 0)

  /** Whether [pod] is still there [Attention.DELETION_GRACE] past the end of its grace period: Now lists it, its page marks it. */
  fun stuck(pod: KubePod, now: Instant): Boolean = ends(pod)?.let { it < now.minus(Attention.DELETION_GRACE) } ?: false

  /**
   * Whether the container of [status] ended in error because [pod] was asked to go: such an end
   * is no failure, whatever its exit code. A pod that restarts its containers (restart policy
   * Always or OnFailure) runs them until then. One that never restarts them may have failed
   * before: its container counts as stopped when it ended at most [STOP_SLACK] before the
   * deletion timestamp, or does not say when. Once its containers are stopped, the kubelet
   * deletes the pod again with no grace, and the deletion timestamp moves to that moment.
   */
  fun stoppedBy(pod: KubePod, status: ContainerStatus): Boolean {
    val asked = asked(pod) ?: return false
    val end = status.state.terminated?.takeIf { it.failed } ?: return false
    if (pod.spec.restartPolicy != "Never") return true
    val at = end.finishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return true
    return !at.isBefore(asked.minus(STOP_SLACK))
  }

  /** The seconds a pod that asks for no other time has to stop. */
  private const val USUAL_GRACE = 30L

  /** How long before its pod's deletion timestamp a container that never restarts may have been stopped by it. */
  private val STOP_SLACK: Duration = Duration.ofMinutes(1)

  /** What the kubelet could not do to stop [pod] since it was asked to go, by the last of [events], those about it; null when it says nothing of that. */
  fun refused(pod: KubePod, events: Collection<KubeEvent>): Txt? {
    val asked = asked(pod) ?: return null
    return events.filter { it.reason == "FailedKillPod" && it.lastSeen?.isBefore(asked) == false }.maxByOrNull { it.lastSeen ?: Instant.MIN }?.said?.removePrefix("error killing pod: ")?.let(::raw)
  }

  /** Since when [pod] is terminating, with the grace period it is within when that is a long one, then the finalizers that hold it. */
  fun said(pod: KubePod, now: Instant): Txt? {
    val ends = ends(pod) ?: return null
    val length = ObjectFacts.age(Duration.between(asked(pod), now))
    val given = pod.metadata.deletionGracePeriodSeconds?.takeIf { it > USUAL_GRACE && now.isBefore(ends) }
    if (given != null) return txt(R.string.pod_terminating_given, length, ObjectFacts.age(Duration.ofSeconds(given)))
    val held = pod.metadata.finalizers.takeIf { now.isAfter(ends) }.orEmpty()
    return if (held.isEmpty()) txt(R.string.pod_terminating, length) else plural(R.plurals.pod_terminating_held, held.size, length, held.joinToString())
  }
}
