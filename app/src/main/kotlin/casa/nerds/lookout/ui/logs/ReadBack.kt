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
}

/**
 * A source of a log read back: [key] names it, [mine] tells its lines among the log's (never a
 * marker), [read] answers its newest lines, as many as asked, oldest first, or with [whole] all it
 * keeps whatever is asked. Its lines are found again as a reconnect finds them ([sameLine]),
 * with [drifting] for the kernel's.
 */
internal class OlderSource(
  val key: String,
  val mine: (LogLine) -> Boolean,
  val drifting: Boolean = false,
  val whole: Boolean = false,
  val read: suspend (count: Int) -> SourceRead,
)

/**
 * What a source answered to a read back: its [lines], and how many it [answered], blank ones
 * included, which a read drops: a read is full when the source answered as many as asked.
 */
internal class SourceRead(val lines: List<LogLine>, val answered: Int = lines.size)

/** What one source gave in a round: its older [lines] taken, whether it is at its [start], and how many lines its full read [dropped]. */
private class Answer(val lines: List<LogLine>, val start: Boolean, val dropped: Int)

/** A read back over: the log's [lines] with the older ones in, what is past its oldest line now ([older]), and the sources read to their start ([started]). */
internal data class ReadBackResult(val lines: List<LogLine>, val older: Older, val started: Set<String>)

/**
 * Reads [want] older lines of [sources] into [lines], at most as many as make [cap] in all, in
 * rounds: each source not [started] yet is asked for its share of what is left on top of what is
 * known of it ([lines] and [held]) and of the [gap] lines that waited and were dropped; the lines
 * of its read before the oldest it is known by are older, and the newest of them, up to its
 * share, go in. A source is started once its read was not full and gave no more older lines than
 * its share (the start of what it keeps), or did not hold the oldest line known (it starts after
 * it). A full read that dropped lines (blank ones) asks for as many more at the next round. The rounds go on until [want] is met, every source is started, or
 * the cap leaves no line to share. A source whose read fails is left for this read back; when
 * none gave a line, the failure is the answer.
 *
 * What is past the oldest line then: [Older.START] when every source is started, [Older.CAP] when
 * the cap leaves no line for the others, else [Older.MORE].
 */
internal suspend fun readBack(lines: List<LogLine>, held: List<LogLine>, sources: List<OlderSource>, started: Set<String>, want: Int, cap: Int = ReadBack.MAX_LINES, gap: Int = 0): ReadBackResult {
  var now = lines
  val done = started.filterTo(HashSet()) { k -> sources.any { it.key == k } }
  val failed = LinkedHashMap<String, Throwable>()
  // Lines a source answered that a read dropped (blank ones): asked for besides at its next round, so a full read reaches older lines.
  val extra = HashMap<String, Int>()
  var left = minOf(want, cap - lines.size)
  var added = 0
  var round = 0
  while (round++ < ReadBack.ROUNDS) {
    val open = sources.filter { it.key !in done && it.key !in failed }
    val share = if (open.isEmpty()) 0 else left / open.size
    if (share == 0) break
    val answers =
      coroutineScope {
        open.map { source ->
          async {
            val known = (now + held).filter(source.mine)
            val count = known.size + gap + share + ReadBack.SLACK + (extra[source.key] ?: 0)
            source to runCatching { source.read(count) }.map { read ->
              val older = olderThan(read.lines, known, source.drifting)
              val full = !source.whole && read.answered >= count
              // Fewer older lines than asked from a full read: the read dropped some, the source holds more. None, and none
              // dropped: it writes faster than it is read, and ends here rather than be read again and again.
              val dropped = if (full) read.answered - read.lines.size else 0
              Answer(older.orEmpty().takeLast(share), start = older == null || !full && older.size <= share || older.isEmpty() && dropped == 0, dropped = dropped)
            }
          }
        }.awaitAll()
      }
    val taken = ArrayList<List<LogLine>>()
    for ((source, answer) in answers) {
      answer.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it else failed[source.key] = it }
      answer.getOrNull()?.let { a ->
        if (a.start) done += source.key
        if (a.lines.isNotEmpty()) taken += a.lines
        extra[source.key] = (extra[source.key] ?: 0) + a.dropped
      }
    }
    val got = taken.sumOf { it.size }
    // One source: its older lines come before the log's. Several: each one's go in by time among the others'.
    if (got > 0) now = if (sources.size == 1) taken.single() + now else LogLine.merge(listOf(now) + taken)
    left -= got
    added += got
  }
  if (added == 0) failed.values.firstOrNull()?.let { throw it }
  val open = sources.count { it.key !in done }
  val older =
    when {
      open == 0 -> Older.START
      cap - now.size < open -> Older.CAP
      else -> Older.MORE
    }
  return ReadBackResult(now, older, done)
}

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
