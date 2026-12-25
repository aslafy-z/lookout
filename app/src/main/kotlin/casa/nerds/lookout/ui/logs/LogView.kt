package casa.nerds.lookout.ui.logs

import java.util.IdentityHashMap

/** What the pane shows of a log: the lines its filters leave, and what its chips say. */
class LogView(
  /** The lines this was worked out from: a pane holding other ones is still waiting for theirs. */
  val source: List<LogLine>,
  val shown: List<LogLine>,
  /** How many failures the lines matching the text filter hold: an error line and the lines of its block ([ErrorBlocks]) are one. */
  val errors: Int,
  /** Whether the log is written in JSON or logfmt, so reading it apart can be offered. */
  val structured: Boolean,
  /** The key of the row of each line of [shown]: its id, which stays as lines come; a line there again gets one of its own. */
  val keys: List<Any> = keys(shown),
  /** How each line of [shown] is drawn, with the lines around it. */
  val looks: List<LineLook> = List(shown.size) { LineLook() },
) {
  /** The index in [shown] of the line of each row key, worked out with the view, off the main thread. */
  val rows: Map<Any, Int> = HashMap<Any, Int>(keys.size * 2).also { m -> keys.forEachIndexed { i, k -> m[k] = i } }

  companion object {
    val EMPTY = LogView(emptyList(), emptyList(), 0, false)

    /** The row keys of [lines]: each line's id, and for the same line again, the id and how many times it came. */
    fun keys(lines: List<LogLine>): List<Any> {
      val times = HashMap<Long, Int>()
      return lines.map { line ->
        val n = times.merge(line.seq, 1, Int::plus) ?: 1
        if (n == 1) line.seq else "${line.seq}/$n"
      }
    }
  }
}

/** The index in [shown] of the line [seq] of [source], else of the nearest one shown before it, else of the first; null when the log no longer has it, or shows none. */
internal fun rowOf(seq: Long, source: List<LogLine>, shown: List<LogLine>): Int? {
  val at = source.indexOfFirst { it.seq == seq }
  if (at < 0 || shown.isEmpty()) return null
  val rows = HashMap<Long, Int>(shown.size * 2)
  shown.forEachIndexed { i, line -> rows.putIfAbsent(line.seq, i) }
  return (at downTo 0).firstNotNullOfOrNull { rows[source[it].seq] } ?: 0
}

/** Filters put aside to show the lines written around the line [seq], one of those they left. */
internal data class PutAside(val filter: String, val errorsOnly: Boolean, val seq: Long)

/**
 * Works out the [LogView] of a log off the main thread. A line is read apart once and kept while
 * it stays in the log, so a followed log costs its new lines only, however long it is. One
 * reader serves one pane; its calls run one at a time. Its lines run by source as [runKey] tells
 * them apart ([LineLooks]).
 */
class LogReader {
  private var read = IdentityHashMap<LogLine, LogLine>()

  /** What each line shows of itself ([LineLooks]), for [lookFilter]. */
  private var looked = IdentityHashMap<LogLine, LineLook>()
  private var lookFilter = ""

  @Synchronized
  fun view(lines: List<LogLine>, filter: String, raw: Boolean, errorsOnly: Boolean, runKey: ((LogLine) -> Any?)? = null): LogView {
    val kept = IdentityHashMap<LogLine, LogLine>(lines.size * 2)
    for (line in lines) kept[line] = read[line] ?: StructuredLog.apply(line)
    read = kept
    // A line read apart is another object than the line as written.
    val structured = lines.takeLast(DETECT).any { kept[it] !== it }
    val readable = if (structured && !raw) lines.map { kept.getValue(it) } else lines
    val matching = LogLine.filter(readable, filter)
    // An error and the lines written with it (its traceback) are one failure: counted once, shown whole.
    val blocks = ErrorBlocks()
    val places = matching.map(blocks::next)
    val errors = places.count { it == ErrorBlocks.Place.OPENS }
    val alone = if (errorsOnly) matching.indices.filter { places[it] != ErrorBlocks.Place.OUTSIDE } else null
    val shown = alone?.map { matching[it] } ?: matching
    // What a line shows of itself is kept while the filter is the same.
    if (filter != lookFilter) looked = IdentityHashMap()
    lookFilter = filter
    val looks = LineLooks.of(shown, filter, runKey, looked, places = alone?.map { places[it] })
    // Only the lines still in the log are kept.
    if (looked.size > shown.size * 2) looked = IdentityHashMap<LogLine, LineLook>().also { kept -> shown.forEach { l -> looked[l]?.let { kept[l] = it } } }
    return LogView(lines, shown, errors, structured, looks = looks)
  }

  private companion object {
    /** The newest lines tell the format: a log can start with a plain banner. */
    const val DETECT = 200
  }
}
