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
  val read: suspend (count: Int) -> List<LogLine>,
)

/** A read back over: the log's [lines] with the older ones in, what is past its oldest line now ([older]), and the sources read to their start ([started]). */
internal data class ReadBackResult(val lines: List<LogLine>, val older: Older, val started: Set<String>)

/**
 * Reads [want] older lines of [sources] into [lines], at most as many as make [cap] in all, in
 * rounds: each source not [started] yet is asked for its share of what is left on top of what is
 * known of it ([lines] and [held]); the lines of its read before the oldest it is known by are
 * older, and the newest of them, up to its share, go in. A source is started once it gave fewer
 * older lines than its share and its read was not full (the start of what it keeps), or gave none
 * (it no longer holds the oldest line known, or writes faster than it is read). The rounds go on
 * until [want] is met, every source is started, or the cap leaves no line to share.
 *
 * What is past the oldest line then: [Older.START] when every source is started, [Older.CAP] when
 * the cap leaves no line for the others, else [Older.MORE].
 */
internal suspend fun readBack(lines: List<LogLine>, held: List<LogLine>, sources: List<OlderSource>, started: Set<String>, want: Int, cap: Int = ReadBack.MAX_LINES): ReadBackResult {
  var now = lines
  val done = started.filterTo(HashSet()) { k -> sources.any { it.key == k } }
  var left = minOf(want, cap - lines.size)
  var round = 0
  while (round++ < ReadBack.ROUNDS) {
    val open = sources.filter { it.key !in done }
    val share = if (open.isEmpty()) 0 else left / open.size
    if (share == 0) break
    val answers =
      coroutineScope {
        open.map { source ->
          async {
            val known = (now + held).filter(source.mine)
            val count = known.size + share + ReadBack.SLACK
            val read = source.read(count)
            val older = olderThan(read, known, source.drifting)
            val full = !source.whole && read.size >= count
            val start = older.isNullOrEmpty() || older.size <= share && !full
            source.key to (older.orEmpty().takeLast(share) to start)
          }
        }.awaitAll()
      }
    answers.forEach { (k, answer) -> if (answer.second) done += k }
    val taken = answers.map { it.second.first }
    val added = taken.sumOf { it.size }
    // One source: its older lines come before the log's. Several: each one's go in by time among the others'.
    now = if (sources.size == 1) taken.single() + now else LogLine.merge(listOf(now) + taken.filter { it.isNotEmpty() })
    left -= added
  }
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
