package casa.nerds.lookout.ui.logs

import java.util.IdentityHashMap

/** What the pane shows of a log: the lines its filters leave, and what its chips say. */
class LogView(
  /** The lines this was worked out from: a pane holding other ones is still waiting for theirs. */
  val source: List<LogLine>,
  val shown: List<LogLine>,
  /** How many of the lines matching the text filter are errors, shown alone or not. */
  val errors: Int,
  /** Whether the log is written in JSON or logfmt, so reading it apart can be offered. */
  val structured: Boolean,
) {
  companion object {
    val EMPTY = LogView(emptyList(), emptyList(), 0, false)
  }
}

/**
 * Works out the [LogView] of a log off the main thread. A line is read apart once and kept while
 * it stays in the log, so a followed log costs its new lines only, however long it is. One
 * reader serves one pane; its calls run one at a time.
 */
class LogReader {
  private var read = IdentityHashMap<LogLine, LogLine>()

  @Synchronized
  fun view(lines: List<LogLine>, filter: String, raw: Boolean, errorsOnly: Boolean): LogView {
    val kept = IdentityHashMap<LogLine, LogLine>(lines.size * 2)
    for (line in lines) kept[line] = read[line] ?: StructuredLog.apply(line)
    read = kept
    // A line read apart is another object than the line as written.
    val structured = lines.takeLast(DETECT).any { kept[it] !== it }
    val readable = if (structured && !raw) lines.map { kept.getValue(it) } else lines
    val matching = LogLine.filter(readable, filter)
    val errors = matching.count { it.isError }
    return LogView(lines, if (errorsOnly) matching.filter { it.isError } else matching, errors, structured)
  }

  private companion object {
    /** The newest lines tell the format: a log can start with a plain banner. */
    const val DETECT = 200
  }
}
