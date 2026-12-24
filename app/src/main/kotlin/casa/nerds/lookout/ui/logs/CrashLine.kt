package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubeClient
import kotlinx.coroutines.CancellationException

/**
 * The line that says why [container] of [pod] stopped ([crashLine]), in the log of its [previous]
 * run when asked for, else of the current one; null when neither has any. The kubelet answers 200
 * with "unable to retrieve container logs ..." once a previous run's log is gone, so that text
 * counts as no log.
 */
suspend fun KubeClient.crashLine(namespace: String, pod: String, container: String?, previous: Boolean): String? {
  for (prev in listOf(previous, false).distinct()) {
    val text =
      try {
        logs(namespace, pod, container, prev, tailLines = CRASH_LINES).trim()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        continue
      }
    if (text.isNotEmpty() && !text.startsWith("unable to retrieve container logs")) return crashLine(text.lines().map { LogLine.parse(it) })
  }
  return null
}

/**
 * Of the last [lines] of a run, the last error: a program often ends on a hint, the time of a lock
 * or its stack. An indented line (a frame of a stack, which may be named after an error) comes
 * after the others. The last line when none is an error.
 */
internal fun crashLine(lines: List<LogLine>): String? {
  val errors = lines.filter { it.isError }
  return (errors.lastOrNull { it.text.firstOrNull()?.isWhitespace() == false } ?: errors.lastOrNull() ?: lines.lastOrNull())?.text?.trim()
}

/** How far back the error is looked for: past the stack of a Java or Go program, not into the work before it. */
private const val CRASH_LINES = 40
