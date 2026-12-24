package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/**
 * The pods that are ready again after their readiness probe failed. Such a pod left its Services
 * and came back with no restart: nothing it is now tells of it. Its Ready condition says since
 * when it is ready, and its events what the probe got.
 */
object ReadyAgain {
  /** A pod that turns ready this soon after its containers started was starting. The last failure of its probe is as close to its return. */
  private val STARTS: Duration = Duration.ofMinutes(10)

  /** How long a return is told, which is as long as a cluster keeps its events. */
  private val TOLD: Duration = Duration.ofHours(1)

  private class Return(val pod: String, val at: Instant, val probe: String)

  /** What to say at [now] of [pods], as the [events] about them tell; [named] on the page of what made them, where a pod goes by its name. Null when none came back. */
  fun of(pods: Collection<KubePod>, events: Collection<KubeEvent>, named: Boolean, now: Instant): Txt? {
    val back = pods.mapNotNull { of(it, EventFold.about(events, it.metadata.uid), now) }.sortedByDescending { it.at }
    val last = back.firstOrNull() ?: return null
    val ago = ObjectFacts.ago(last.at, now)
    val said = if (named) txt(R.string.pod_named_was_not_ready, last.pod, ago) else txt(R.string.pod_was_not_ready, ago)
    val more = (back.size - 1).takeIf { it > 0 }?.let { plural(R.plurals.pods_were_not_ready_more, it, it) }
    return joined("\n", listOfNotNull(said, more).joined(" · "), raw(last.probe))
  }

  private fun of(pod: KubePod, about: List<KubeEvent>, now: Instant): Return? {
    if (pod.status.phase != "Running" || pod.problem != null || pod.metadata.deletionTimestamp != null) return null
    val ready = pod.status.conditions.firstOrNull { it.type == "Ready" && it.status == "True" }?.lastTransitionTime?.let(::instant) ?: return null
    if (Duration.between(ready, now) > TOLD) return null
    val started = pod.status.containerStatuses.mapNotNull { it.state.running?.startedAt?.let(::instant) }.maxOrNull() ?: return null
    if (Duration.between(started, ready) < STARTS) return null
    val failed = about.filter { it.reason == "Unhealthy" && it.said.startsWith("Readiness probe") && it.lastSeen?.isBefore(ready - STARTS) == false }.maxByOrNull { it.lastSeen ?: Instant.MIN } ?: return null
    return Return(pod.metadata.name, ready, failed.said.lineSequence().first().trim())
  }

  private fun instant(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()
}
