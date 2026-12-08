package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import java.time.Instant

/** What the page of a pod says is wrong, under its headline. */
object PodTrouble {

  /**
   * The reason a container of [pod] fails, or the pod's own (Evicted). A pod with nothing failing
   * that does not start or is not ready says why in the scheduler's message or in its last
   * warning among [events], the events about it. A pod asked to go has none: its headline says
   * so ([PodDeletion.said]).
   */
  fun of(pod: KubePod, events: Collection<KubeEvent>): Txt? {
    if (pod.metadata.deletionTimestamp != null) return null
    return (pod.problem ?: pod.status.reason ?: waitingFor(pod, events))?.let(::raw)
  }

  private fun waitingFor(pod: KubePod, events: Collection<KubeEvent>): String? {
    if (pod.isUnschedulable) return pod.unschedulableMessage
    if (pod.starting == null && pod.notReadySince == null) return null
    // A warning from before the pod got its node (FailedScheduling) is over once it has one.
    val scheduled = pod.status.conditions.firstOrNull { it.type == "PodScheduled" && it.status == "True" }?.lastTransitionTime?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val since = if (scheduled == null) events else events.filter { it.lastSeen?.isBefore(scheduled) != true }
    return EventFold.lastPodWarnings(since)[pod.metadata.namespace.orEmpty() to pod.metadata.name]
  }
}
