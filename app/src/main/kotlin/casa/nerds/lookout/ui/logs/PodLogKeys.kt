package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.LogTarget
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.OwnedLog
import casa.nerds.lookout.navigation.logOwner

/** The log of [pod], on the container that needs a look ([PodLogs.target]), with the page it belongs to. */
fun podLogs(pod: KubePod, preferPrevious: Boolean): OwnedLog = logsKey(pod, PodLogs.target(pod, preferPrevious))

/** The log of [container] of [pod], with the page it belongs to. */
fun podLogs(pod: KubePod, container: String): OwnedLog = logsKey(pod, PodLogs.target(pod, container))

/**
 * The log of [workload], whose [pods] these are: its own, which goes on with the pods that come
 * after these, even when it has one. It opens on [failing] when there is one: on the
 * container that needs a look, and on that pod's run before when it tells why. The log of a pod
 * for what runs none itself (a pod of no workload, the static pods of a Node, the pods a Service picks).
 */
fun workloadLogs(workload: WorkloadRef, pods: List<KubePod>, failing: KubePod? = pods.firstOrNull { it.problem != null }): OwnedLog {
  val owned = workload.kind !in RUN_NONE && pods.any { it.belongsTo(workload) && (workload.kind == "Job" || it.status.phase != "Succeeded") }
  if (!owned) return if (failing != null) podLogs(failing, preferPrevious = true) else pods.first().let { OwnedLog(LogsKey(it.metadata.namespace.orEmpty(), it.metadata.name), logOwner(it)) }
  val target = failing?.let { PodLogs.target(it, preferPrevious = true) }
  val log = LogsKey(workload.namespace, workload.name, target?.container, target?.previous == true, workload.kind, pod = failing?.metadata?.name?.takeIf { target?.previous == true })
  return OwnedLog(log, ObjectKey(workload.kind, workload.namespace, workload.name))
}

/** The kinds a pod names as its workload that make no pod in its place. */
private val RUN_NONE = setOf("Pod", "Node")

private fun logsKey(pod: KubePod, target: LogTarget) = OwnedLog(LogsKey(pod.metadata.namespace.orEmpty(), pod.metadata.name, target.container, target.previous), logOwner(pod))
