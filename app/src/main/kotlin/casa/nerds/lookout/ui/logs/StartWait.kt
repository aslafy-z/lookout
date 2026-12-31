package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodLogs

/**
 * A container that has not started yet, so that the API server refuses its log: it waits for the
 * container [on], which comes before it (null: for its machine, a volume or its image), and
 * [reason] says why it cannot start, or why [on] fails; null while nothing is wrong.
 */
data class StartWait(val on: String?, val reason: String?) : TailStop {
  companion object {
    private const val UNSCHEDULABLE = "Unschedulable"

    /** What [container] of [pod] waits for; null when it has a log to read, or never will. */
    fun of(pod: KubePod, container: String?): StartWait? {
      if (container == null || pod.status.phase == "Failed" || pod.status.phase == "Succeeded") return null
      val spec = pod.spec
      val inits = spec.initContainers.map { it.name }
      val before =
        when (container) {
          in inits -> inits.takeWhile { it != container }
          in spec.containers.map { it.name } -> inits
          in spec.ephemeralContainers.map { it.name } -> emptyList()
          else -> return null
        }
      val status = (pod.status.initContainerStatuses + pod.status.containerStatuses + pod.status.ephemeralContainerStatuses).firstOrNull { it.name == container }
      if (PodLogs.hasLog(status)) return null
      if (pod.isUnschedulable) return StartWait(null, UNSCHEDULABLE)
      if (spec.nodeName.isNullOrEmpty()) return StartWait(null, null)
      if (status?.failing == true) return StartWait(null, status.state.waiting?.reason)
      val sidecars = spec.sidecars.toSet()
      for (name in before) {
        val first = pod.status.initContainerStatuses.firstOrNull { it.name == name }
        // A sidecar lets the next ones start once it runs, a plain init container once it ended well.
        val passed = if (name in sidecars) first?.state?.running != null else first?.completed == true
        if (!passed) return StartWait(name, first?.takeIf { it.failing }?.state?.let { it.waiting?.reason ?: it.terminated?.reason })
      }
      return StartWait(null, null)
    }
  }
}
