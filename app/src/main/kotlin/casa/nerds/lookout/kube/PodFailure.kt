package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlin.time.toJavaDuration

/** How the last run of a container ended: its code, the [reason] when it says more than the code (OOMKilled), and how long the run [lasted] when the kubelet dates both of its ends. */
data class EndedRun(val exitCode: Int, val reason: String?, val lasted: Duration?)

/**
 * What a failing pod says of its failure past its reason, told by the container its Logs opens
 * on: how its last run ended ([run]), when the kubelet starts it again ([retryAt]), what was
 * [said] of it (by the kubelet of a container that cannot start, by the container itself as it
 * ended), and whether it has a log to read ([hasLog]). [memory] says that the last run was killed
 * for memory, and the limit it had, and [killed] names the container: the kernel kills without a word, so its log does not tell.
 * [image] says why its image cannot be pulled, in Lookout's words where it has some for what was [said].
 */
data class PodFailure(val run: EndedRun?, val retryAt: Instant?, val said: String?, val hasLog: Boolean, val memory: Txt? = null, val image: Txt? = null, val killed: String? = null) {
  companion object {
    internal const val KILLED_FOR_MEMORY = "OOMKilled"

    /** The reasons that say no more than an exit code does. */
    private val PLAIN = setOf("Error", "Completed")

    /** "back-off 5m0s restarting failed container=app pod=...": how long the kubelet waits from the end of a run to the next one. */
    private val BACK_OFF = Regex("""^back-off (\S+) restarting""")

    /** [logins], once read, tells what the pod gave a registry that refuses its image. With a [container], it tells of that one. */
    fun of(pod: KubePod, logins: PullLogins? = null, container: String? = null): PodFailure {
      // The node put it out: its containers say nothing of why, and their logs went with them. Of a shutdown its message says no more than its reason.
      if (pod.lost) return PodFailure(null, null, pod.status.message?.trim()?.ifEmpty { null }?.takeIf { pod.status.reason != KubePod.SHUTDOWN }, hasLog = false)
      val name = container ?: PodLogs.target(pod, preferPrevious = true).container
      val status = (pod.status.initContainerStatuses + pod.status.containerStatuses).firstOrNull { it.name == name }
      // A line of the pod table names no container: only a container that never started is known to have no log.
      if (name == null || status == null) return PodFailure(null, null, null, hasLog = pod.restarts > 0 || pod.problem?.let(Reason::ofFailure) == Reason.CRASH)
      val waiting = status.state.waiting
      val ended = status.state.terminated ?: status.lastState.terminated
      val finished = instant(ended?.finishedAt)
      val backOff = waiting?.message?.let { BACK_OFF.find(it) }?.let { kotlin.time.Duration.parseOrNull(it.groupValues[1]) }?.toJavaDuration()
      val cannotStart = waiting?.reason?.let(Reason::ofFailure).let { it == Reason.IMAGE || it == Reason.CONFIG }
      val said = (if (cannotStart) waiting?.message else ended?.message)?.trim()?.ifEmpty { null }
      return PodFailure(
        run = ended?.let { EndedRun(it.exitCode, it.reason?.takeIf { r -> r !in PLAIN }, lasted(instant(it.startedAt), finished)) },
        retryAt = if (finished != null && backOff != null) finished.plus(backOff) else null,
        said = said,
        hasLog = PodLogs.hasLog(status),
        memory = if (ended?.reason == KILLED_FOR_MEMORY) killedForMemory(pod.spec, name) else null,
        image = said?.takeIf { waiting?.reason?.let(Reason::ofFailure) == Reason.IMAGE }?.let { ImagePull.said(it, (pod.spec.initContainers + pod.spec.containers).firstOrNull { c -> c.name == name }?.image, logins) },
        killed = name.takeIf { ended?.reason == KILLED_FOR_MEMORY },
      )
    }

    /** The limit is the one of the [container], else of its pod as a whole. */
    private fun killedForMemory(spec: PodSpec, container: String): Txt {
      val limit = (spec.initContainers + spec.containers).firstOrNull { it.name == container }?.resources?.limits?.get("memory") ?: spec.resources.limits["memory"]
      return if (limit == null) txt(R.string.pod_killed_memory_no_limit) else txt(R.string.pod_killed_memory, ContainerResources.quantity(limit)?.let { ContainerResources.show("memory", it) } ?: limit)
    }

    /** A run the kubelet lost track of is dated 1970, or not at all. */
    private fun lasted(started: Instant?, finished: Instant?): Duration? =
      if (started == null || finished == null || started <= Instant.EPOCH || finished < started) null else Duration.between(started, finished)

    private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }
  }
}
