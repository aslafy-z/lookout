package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.LogTarget
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.navigation.LogsKey

/** The log of [pod], on the container that needs a look ([PodLogs.target]). */
fun podLogs(pod: KubePod, preferPrevious: Boolean): LogsKey = logsKey(pod, PodLogs.target(pod, preferPrevious))

/** The log of [container] of [pod]. */
fun podLogs(pod: KubePod, container: String): LogsKey = logsKey(pod, PodLogs.target(pod, container))

private fun logsKey(pod: KubePod, target: LogTarget) = LogsKey(pod.metadata.namespace.orEmpty(), pod.metadata.name, target.container, target.previous)
