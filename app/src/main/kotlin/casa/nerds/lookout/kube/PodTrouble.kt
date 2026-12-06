package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/** What the page of a pod says is wrong, under its headline. */
object PodTrouble {

  /**
   * A pod asked to go says so first. Else the reason a container of [pod] fails, or the pod's
   * own (Evicted). A pod with nothing failing that does not start or is not ready says why in
   * the scheduler's message or in its last warning among [events], the events about it.
   */
  fun of(pod: KubePod, events: Collection<KubeEvent>, now: Instant = Instant.now()): Txt? =
    terminating(pod, now) ?: (pod.problem ?: pod.status.reason ?: waitingFor(pod, events))?.let(::raw)

  /**
   * Since when [pod] is being deleted, counted from the request: its deletion timestamp is the
   * end of its grace period. Once that is over, the finalizers still on it are what holds it.
   */
  private fun terminating(pod: KubePod, now: Instant): Txt? {
    val ends = pod.metadata.deletionTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
    val length = ObjectFacts.age(Duration.between(ends.minusSeconds(pod.metadata.deletionGracePeriodSeconds ?: 0), now))
    val held = pod.metadata.finalizers.takeIf { now.isAfter(ends) }.orEmpty()
    return if (held.isEmpty()) txt(R.string.pod_terminating, length) else plural(R.plurals.pod_terminating_held, held.size, length, held.joinToString())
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
