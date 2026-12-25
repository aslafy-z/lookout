package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.txt
import java.time.Instant

/**
 * The containers the kubelet stopped because a probe of theirs failed. Only its events tell: the
 * container ends with the code of any stop, and its log with whatever it wrote last.
 */
object ProbeStops {
  /** How the kubelet says it as it stops a container, in an event that is no warning. */
  private val STOPPED = Regex("""^Container (\S+) failed (liveness|startup) probe""")

  /** The probe that ended the last run of the container each of [pods] fails by, by the name of the pod, as the [events] about them tell. */
  fun of(pods: Collection<KubePod>, events: Collection<KubeEvent>): Map<String, Txt> =
    pods.mapNotNull { pod -> of(pod, EventFold.about(events, pod.metadata.uid))?.let { pod.metadata.name to it } }.toMap()

  private fun of(pod: KubePod, about: List<KubeEvent>): Txt? {
    val name = PodLogs.target(pod, preferPrevious = true).container
    val ended = (pod.status.initContainerStatuses + pod.status.containerStatuses).firstOrNull { it.name == name }?.let { it.state.terminated ?: it.lastState.terminated }
    val started = ended?.startedAt?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
    val over = ended.finishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
    // An event of another run, the one before or the one a probe stops now, says nothing of how this one ended.
    val recent = about.filter { e -> e.lastSeen?.let { !it.isBefore(started) && over?.isBefore(it) != true } == true }.sortedByDescending { it.lastSeen }
    val probe = recent.filter { it.reason == "Killing" }.firstNotNullOfOrNull { e -> STOPPED.find(e.said)?.takeIf { it.groupValues[1] == name } }?.groupValues?.get(2) ?: return null
    val failed = "$probe probe failed: "
    val answer = recent.firstOrNull { it.reason == "Unhealthy" && it.said.startsWith(failed, ignoreCase = true) }?.said?.drop(failed.length)?.lineSequence()?.first()?.trim()
    val words = txt(if (probe == "startup") R.string.pod_stopped_startup else R.string.pod_stopped_liveness)
    return if (answer.isNullOrEmpty()) words else words + ": $answer"
  }
}
