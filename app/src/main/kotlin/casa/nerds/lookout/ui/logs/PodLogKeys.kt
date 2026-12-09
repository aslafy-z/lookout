package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.LogTarget
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.OwnedLog
import casa.nerds.lookout.navigation.logOwner

/** The log of [pod], on the container that needs a look ([PodLogs.target]), with the page it belongs to. */
fun podLogs(pod: KubePod, preferPrevious: Boolean): OwnedLog = logsKey(pod, PodLogs.target(pod, preferPrevious))

/** The log of [container] of [pod], with the page it belongs to. */
fun podLogs(pod: KubePod, container: String): OwnedLog = logsKey(pod, PodLogs.target(pod, container))

private fun logsKey(pod: KubePod, target: LogTarget) = OwnedLog(LogsKey(pod.metadata.namespace.orEmpty(), pod.metadata.name, target.container, target.previous), logOwner(pod))
