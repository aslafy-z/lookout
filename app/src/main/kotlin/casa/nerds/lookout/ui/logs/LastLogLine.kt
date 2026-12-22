package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubeClient
import kotlinx.coroutines.CancellationException

/**
 * The last line [container] of [pod] logged, of its [previous] run when asked for, else of the
 * current one; null when neither has any. The kubelet answers 200 with "unable to retrieve
 * container logs ..." once a previous run's log is gone, so that text counts as no log.
 */
suspend fun KubeClient.lastLogLine(namespace: String, pod: String, container: String?, previous: Boolean): String? {
  for (prev in listOf(previous, false).distinct()) {
    val text =
      try {
        logs(namespace, pod, container, prev, tailLines = 3).trim()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        continue
      }
    if (text.isNotEmpty() && !text.startsWith("unable to retrieve container logs")) return LogLine.parse(text.lines().last()).text
  }
  return null
}
