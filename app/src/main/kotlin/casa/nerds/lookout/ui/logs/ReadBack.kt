package casa.nerds.lookout.ui.logs

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * How a log is read back past the lines it opened on, toward the start of what its sources give.
 * A source answers its newest lines, as many as asked (a pod's container through the kubelet's
 * `tailLines`, a Talos service's `tail_lines`), or all it keeps (the kernel's buffer): a read of
 * more lines than are known of it holds the older ones before them.
 */
object ReadBack {
  /**
   * The most lines a log holds once read back, as a history: older lines are read while the log
   * is paused, and following it again keeps the newest [LogOpening.MAX_LINES].
   */
  const val MAX_LINES = 5_000

  /** The older lines a scroll near the oldest line asks for, of every source together. */
  const val PAGE = 1_000

  /**
   * Lines asked of a source besides the ones known and the ones wanted: what it writes between
   * the two, and blank lines a read drops, so its read still holds the oldest line known.
   */
  const val SLACK = 100

  /** The most rounds of reads in one read back, as a bound: each round takes lines or ends a source. */
  const val ROUNDS = 8

  /** The most lines asked of a source whose reads do not reach the lines known: past it they are out of reach. */
  const val REACH = 4 * MAX_LINES
}

/**
 * A source of a log read back: [key] names it, [mine] tells its lines among the log's (never a
 * marker), [read] answers its newest lines, as many as asked, oldest first, or with [whole] all it
 * keeps whatever is asked. Its lines are found again as a reconnect finds them ([sameLine]),
 * with [drifting] for the kernel's. [marks] tells the markers of it among the log's: past the last
 * hole ([LogMarker.hole]), or the start of the pod or of the run, its lines do not follow on.
 */
internal class OlderSource(
  val key: String,
  val mine: (LogLine) -> Boolean,
  val drifting: Boolean = false,
  val whole: Boolean = false,
  val marks: (LogLine) -> Boolean = { false },
  val read: suspend (count: Int) -> SourceRead,
)

/**
 * What a source answered to a read back: its [lines], and how many it [answered], blank ones
 * included, which a read drops: a read is full when the source answered as many as asked.
 */
internal class SourceRead(val lines: List<LogLine>, val answered: Int = lines.size)

/**
 * What one source gave in a round: its older [lines] taken, whether it is at its [start], and the
 * lines it sent for each one kept ([rate]). They go after [mark], which goes when they [close] its
 * hole. The read was full and does not hold the lines known: [lost], and [beyond] once they are out of reach.
 */
private class Answer(val lines: List<LogLine>, val start: Boolean, val rate: Double, val mark: LogLine? = null, val close: Boolean = false, val lost: Boolean = false, val beyond: Boolean = false)

/** The lines shown of a source that follow on to its newest: [lines], and the ones [above] the last [mark] they start after. */
private class Known(val lines: List<LogLine>, val above: List<LogLine>, val mark: LogLine?)

private fun OlderSource.known(lines: List<LogLine>): Known {
  val at = lines.indexOfLast { it.marker != null && marks(it) }
  if (at < 0) return Known(lines.filter(mine), emptyList(), null)
  return Known(lines.subList(at + 1, lines.size).filter(mine), lines.subList(0, at).filter(mine), lines[at])
}

/** A read back over: the log's [lines] with the older ones in, what is past its oldest line now ([older]), and the sources read to their start ([started]). */
internal data class ReadBackResult(val lines: List<LogLine>, val older: Older, val started: Set<String>)

/**
 * Reads [want] older lines of [sources] into [lines], at most as many as make [cap] in all, in
 * rounds: each source not [started] yet is asked for its share of what is left on top of what is
 * known of it ([lines] and [held]) and of the [gap] lines that waited and were dropped, scaled by
 * the blank lines its last read dropped (a source counts them, a read leaves them out); the lines
 * of its read before the oldest it is known by are older, and the newest of them, up to its
 * share, go in. A source is started once its read was not full and gave no more older lines than
 * its share (the start of what it keeps), or did not hold the oldest line known though it was not
 * full (it starts after it). A full read that does not hold it is asked again for twice as many,
 * up to [ReadBack.REACH]. Under a hole ([OlderSource.marks]) the lines missing are read first, in
 * their place: the marker goes once they reach the line above it, and stays where the source has
 * no more of them. The rounds go on until [want] is met, every source is started, or
 * the cap leaves no line to share. A source whose read fails is left for this read back; when
 * none gave a line, the failure is the answer. Rounds that give no line and start no source (a
 * source that writes faster than it is read) end it at its start, so a read back never runs again
 * for nothing.
 *
 * With [holes], only the lines missing under the last hole of each source are read: a source is
 * left once its hole closes, and one that gave nothing is not taken as read to its start.
 * [interleaved] tells that the log has lines of other sources too, so lines go in by their time.
 *
 * What is past the oldest line then: [Older.START] when every source is started, [Older.CAP] when
 * the cap leaves no line for the others, when a source's lines are out of reach, or when more
 * lines were dropped while waiting than a log holds, else [Older.MORE].
 */
internal suspend fun readBack(lines: List<LogLine>, held: List<LogLine>, sources: List<OlderSource>, started: Set<String>, want: Int, cap: Int = ReadBack.MAX_LINES, gap: Int = 0, holes: Boolean = false, interleaved: Boolean = sources.size > 1): ReadBackResult {
  if (gap > cap) return ReadBackResult(lines, Older.CAP, started)
  var now = lines
  val done = started.filterTo(HashSet()) { k -> sources.any { it.key == k } }
  val failed = LinkedHashMap<String, Throwable>()
  // Lines a source sends for each one a read keeps, from its last read: above 1 when it writes blank lines.
  val ratio = HashMap<String, Double>()
  // How many times more a source is asked for, doubled while its reads do not hold the lines known.
  val stretch = HashMap<String, Int>()
  val beyond = HashSet<String>()
  // With [holes], the sources whose hole closed.
  val closed = HashSet<String>()
  var left = minOf(want, cap - lines.size)
  var added = 0
  var asked = false
  var round = 0
  while (round++ < ReadBack.ROUNDS) {
    val open = sources.filter { it.key !in done && it.key !in failed && it.key !in beyond && it.key !in closed }
    if (open.isEmpty() || left <= 0) break
    // Each its part of what is left, the first ones a line more until none is left over.
    val parts = open.indices.map { left / open.size + if (it < left % open.size) 1 else 0 }
    val answers =
      coroutineScope {
        open.mapIndexed { i, source ->
          val share = parts[i]
          async {
            // No line left for it this round: it is not asked.
            if (share == 0) return@async source to Result.success(Answer(emptyList(), start = false, rate = ratio[source.key] ?: 1.0))
            val shown = source.known(now)
            val known = shown.lines + held.filter(source.mine)
            val count = ((known.size + gap + share) * (ratio[source.key] ?: 1.0)).toInt() * (stretch[source.key] ?: 1) + ReadBack.SLACK
            source to runCatching { source.read(count) }.map { read ->
              val older = olderThan(read.lines, known, source.drifting)
              val full = !source.whole && read.answered >= count
              val rate = if (read.lines.isEmpty()) 1.0 else read.answered.toDouble() / read.lines.size
              if (older == null && full) return@map Answer(emptyList(), start = false, rate = rate, lost = true, beyond = count >= ReadBack.REACH)
              val hole = shown.mark?.marker?.hole == true
              // Above the start of a pod or of a run stand another's lines, unless the marker came a little late: one line tells.
              val sought = if (shown.mark == null) emptyList() else shown.above.takeLast(if (hole) Resume.ANCHOR else 1)
              val joint = if (sought.isEmpty()) -1 else endOf(older.orEmpty(), sought, source.drifting)
              val missing = older.orEmpty().drop(maxOf(joint, 0))
              val fits = missing.size <= share
              Answer(missing.takeLast(share), start = fits && (if (hole) !full && joint < 0 else !full || joint >= 0), rate = rate, mark = shown.mark, close = hole && fits && (joint >= 0 || sought.isEmpty()))
            }
          }
        }.awaitAll()
      }
    asked = true
    val taken = ArrayList<List<LogLine>>()
    var moved = false
    var got = 0
    for ((source, answer) in answers) {
      answer.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it else failed[source.key] = it }
      answer.getOrNull()?.let { a ->
        if (a.start) done += source.key
        if (a.beyond) beyond += source.key
        if (holes && a.close) closed += source.key
        if (a.lost) stretch[source.key] = (stretch[source.key] ?: 1) * 2
        if (a.lost || a.start || a.close || a.lines.isNotEmpty()) moved = true
        val mark = a.mark
        if (mark == null || !mark.marker!!.hole || !a.close && a.lines.isEmpty()) {
          if (a.lines.isNotEmpty()) if (interleaved || mark == null) taken += a.lines else now = placed(now, mark, mark, a.lines)
        } else {
          // The marker stands right before the lines it still misses some of.
          val stays = if (a.close) null else a.lines.firstNotNullOfOrNull { it.instant }?.let { LogMarker.line(mark.source.orEmpty(), mark.marker, it.minusNanos(1), mark.container) } ?: mark
          if (interleaved) {
            now = now.filter { it !== mark }
            taken += listOfNotNull(stays) + a.lines
          } else now = placed(now, mark, stays, a.lines)
        }
        got += a.lines.size
        // A read that dropped more blank lines than thought reaches less far: the next round asks for more.
        if (a.rate > (ratio[source.key] ?: 1.0) * 1.01) moved = true
        ratio[source.key] = a.rate
      }
    }
    // One source: its older lines come before the log's. Several: each one's go in by time among the others'.
    if (taken.isNotEmpty()) now = if (!interleaved) taken.single() + now else LogLine.merge(listOf(now) + taken)
    left -= got
    added += got
    if (!moved && answers.any { it.second.isSuccess }) break
  }
  if (added == 0) failed.values.firstOrNull()?.let { throw it }
  // Nothing taken and nothing started from what answered: those sources end here.
  if (asked && added == 0 && !holes) sources.forEach { if (it.key !in failed && it.key !in beyond) done += it.key }
  val open = sources.count { it.key !in done }
  val older =
    when {
      open == 0 -> Older.START
      cap - now.size < open || open == beyond.size -> Older.CAP
      else -> Older.MORE
    }
  return ReadBackResult(now, older, done)
}

/** [lines] with [mark] replaced by [stays], when it does, and [found] right after its place. */
internal fun placed(lines: List<LogLine>, mark: LogLine, stays: LogLine?, found: List<LogLine>): List<LogLine> {
  val at = lines.indexOfFirst { it === mark }
  return lines.subList(0, at) + listOfNotNull(stays) + found + lines.subList(at + 1, lines.size)
}

/** Where the last copy of [last] ends in [read], -1 when it is not there. */
private fun endOf(read: List<LogLine>, last: List<LogLine>, drifting: Boolean): Int =
  ((read.size - last.size) downTo 0).firstOrNull { i -> last.indices.all { sameLine(read[i + it], last[it], drifting) } }?.let { it + last.size } ?: -1

/**
 * The lines of [read] older than [known], a source's lines on screen and waiting, oldest first:
 * the ones before the first lines known, found where the lines after them can all follow (at
 * most [read]'s size less [known]'s from its start), else wherever they are. All of [read] when
 * nothing is known; null when the first lines known are not in it (the source no longer holds
 * them).
 */
internal fun olderThan(read: List<LogLine>, known: List<LogLine>, drifting: Boolean): List<LogLine>? {
  if (known.isEmpty()) return read
  val anchor = known.take(Resume.ANCHOR)
  val places = (0..read.size - anchor.size).filter { i -> anchor.indices.all { sameLine(read[i + it], anchor[it], drifting) } }
  val at = places.lastOrNull { it <= read.size - known.size } ?: places.firstOrNull() ?: return null
  return read.subList(0, at)
}

/**
 * What is past the oldest line once a log kept its newest lines only, [cut] when some were dropped
 * from its top: what was known of its sources' start no longer holds, and a read back on its way
 * or failed is left, as following again ends it.
 */
internal fun Older.kept(cut: Boolean): Older = if (cut || this == Older.LOADING || this == Older.FAILED) Older.MORE else this
