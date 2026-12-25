package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.txt
import java.time.Instant

/**
 * The containers the kubelet stopped because a probe of theirs failed, or the hook it runs as they
 * start. Only its events tell: the container ends with the code of any stop, and its log with
 * whatever it wrote last.
 */
object KubeletStops {
  /** How the kubelet says it as a probe stops a container, in an event that is no warning. */
  private val STOPPED = Regex("""^Container (\S+) failed (liveness|startup) probe""")

  /** The codes of a container that was told to stop: it ended well, by the signal, or was killed past its time. */
  private val STOP_CODES = setOf(0, 143, 137)

  /** What the output of a command that failed follows, in what the kubelet says of a hook. */
  private const val OUTPUT = ", message: \""

  private const val HOOK_FAILED = "FailedPostStartHook"

  /** What the message of a probe that can stop its container starts with. */
  private val STOPPING = listOf("Liveness probe failed: ", "Startup probe failed: ")

  /** The probe or the hook that ended the last run of the container each of [pods] fails by, by the name of the pod, as the [events] about them tell. */
  fun of(pods: Collection<KubePod>, events: Collection<KubeEvent>): Map<String, Txt> =
    pods.mapNotNull { pod -> of(pod, EventFold.about(events, pod.metadata.uid))?.let { pod.metadata.name to it } }.toMap()

  /** Those of [events] that tell of a stop, with what the probes answered, by the uid of their pod: a pod with no stop is left out. */
  fun byPod(events: Collection<KubeEvent>): Map<String, List<KubeEvent>> =
    events
      .filter { it.involvedObject.kind == "Pod" && !it.involvedObject.uid.isNullOrEmpty() && (tells(it) || it.reason == "Unhealthy" && STOPPING.any(it.said::startsWith)) }
      .groupBy { it.involvedObject.uid.orEmpty() }
      .filterValues { it.any(::tells) }

  private fun tells(event: KubeEvent): Boolean = event.reason == HOOK_FAILED || event.reason == "Killing" && STOPPED.containsMatchIn(event.said)

  /** The probe or the hook that ended the last run of the container [pod] fails by, as the events [about] it tell. */
  fun of(pod: KubePod, about: List<KubeEvent>): Txt? {
    val name = PodLogs.target(pod, preferPrevious = true).container
    val status = (pod.status.initContainerStatuses + pod.status.containerStatuses).firstOrNull { it.name == name } ?: return null
    val ended = status.state.terminated ?: status.lastState.terminated
    val started = ended?.startedAt?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return null
    val over = ended.finishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
    // An event of another run, the one before or the one a probe stops now, says nothing of how this one ended.
    val recent = about.filter { e -> e.lastSeen?.let { !it.isBefore(started) && over?.isBefore(it) != true } == true }.sortedByDescending { it.lastSeen }
    return probe(recent, status.name) ?: hook(recent, status, ended.exitCode, over)
  }

  private fun probe(recent: List<KubeEvent>, container: String): Txt? {
    val probe = recent.filter { it.reason == "Killing" }.firstNotNullOfOrNull { e -> STOPPED.find(e.said)?.takeIf { it.groupValues[1] == container } }?.groupValues?.get(2) ?: return null
    val failed = "$probe probe failed: "
    val answer = recent.firstOrNull { it.reason == "Unhealthy" && it.said.startsWith(failed, ignoreCase = true) && about(it, container) }?.said?.drop(failed.length)?.lineSequence()?.first()?.trim()
    return told(txt(if (probe == "startup") R.string.pod_stopped_startup else R.string.pod_stopped_liveness), answer)
  }

  /** Whether [event] is about [container], or does not say which it is about. */
  private fun about(event: KubeEvent, container: String): Boolean = event.involvedObject.fieldPath?.endsWith("{$container}") != false

  /**
   * The hook of a container that ends by itself fails too, as nothing is left to run it in: the
   * event of one that stopped its container comes before the end. In the same second as an end
   * that a stop explains, either may have come first: only that the hook failed is told.
   */
  private fun hook(recent: List<KubeEvent>, status: ContainerStatus, code: Int, over: Instant?): Txt? {
    val failed = recent.firstOrNull { it.reason == HOOK_FAILED && about(it, status.name) } ?: return null
    val together = failed.lastSeen == over
    if (together && code !in STOP_CODES) return null
    return told(txt(if (together) R.string.pod_hook_failed else R.string.pod_stopped_hook), status.state.waiting?.takeIf { it.reason == KubePod.HOOK_FAILED }?.message?.let(::answer))
  }

  /** What a hook answered, out of what the kubelet [says] of it: the last line its command wrote, else the error. */
  private fun answer(says: String): String? {
    val output = says.substringAfter(OUTPUT, "").removeSuffix("\"").replace("\\n", "\n").replace("\\\"", "\"").lines().lastOrNull { it.isNotBlank() }
    return (output ?: says.substringBefore(OUTPUT).substringAfter(" failed - error: ", "")).trim().removeSuffix(":").let(ContainerStart::arguments)
  }

  private fun told(words: Txt, answer: String?): Txt = if (answer.isNullOrEmpty()) words else words + ": $answer"
}
