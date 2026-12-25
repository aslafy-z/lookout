package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubeClient
import kotlinx.coroutines.CancellationException

/**
 * The line that says why [container] of [pod] stopped ([crashLine]), in the log of its [previous]
 * run when asked for, else of the current one; null when neither has any. The kubelet answers 200
 * with "unable to retrieve container logs ..." once a previous run's log is gone, so that text
 * counts as no log. With [only], the run asked for alone is read: that of a container that runs
 * again, whose current run did not stop.
 */
suspend fun KubeClient.crashLine(namespace: String, pod: String, container: String?, previous: Boolean, only: Boolean = false): String? {
  for (prev in if (only) listOf(previous) else listOf(previous, false).distinct()) {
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
 * Of the last [lines] of a run, the one that says why it stopped: its last words when they tell a
 * failure, else its last error, since a program often ends on a hint or the time of a lock, else
 * its last words. A stack is never told, but a Python exception is, whatever its name.
 */
internal fun crashLine(lines: List<LogLine>): String? {
  fun said(line: LogLine) = line.text.isNotBlank() && !STACK.containsMatchIn(line.text)
  val traceback = lines.indexOfLast { it.text.startsWith(TRACEBACK) }
  val thrown = if (traceback < 0) null else lines.drop(traceback + 1).firstOrNull(::said)
  fun error(line: LogLine) = line === thrown || (line.isError && !NO_ERROR.containsMatchIn(line.text))
  val words = lines.filter(::said)
  val last = words.lastOrNull()
  val told = last?.takeIf { error(it) || FAILURE.containsMatchIn(it.text) } ?: words.lastOrNull(::error) ?: last ?: lines.lastOrNull { it.text.isNotBlank() }
  return told?.text?.trim()
}

private const val TRACEBACK = "Traceback (most recent call last)"

/** A line of a stack: an indented one, the header of a Python traceback, or what Go writes of a goroutine, its calls at the start of their line. */
private val STACK = Regex("""^\s|^Traceback \(|^goroutine \d+ \[|^created by |^panic\(|^[\w./-]+\.[\w.*()\[\]-]+\(.*\)$""")

/** An error field that holds none. */
private val NO_ERROR = Regex("""\berr(or)?"?[=:]\s*"?(nil|<nil>|null|none)\b""", RegexOption.IGNORE_CASE)

/** How a program with no level on its lines says that something failed. */
private val FAILURE = Regex("""\b(failed|cannot|can't|could not|couldn't|unable|denied|refused|not found|no such|already in use)\b""", RegexOption.IGNORE_CASE)

/** How far back the error is looked for: past the stack of a Java or Go program, not into the work before it. */
private const val CRASH_LINES = 40
