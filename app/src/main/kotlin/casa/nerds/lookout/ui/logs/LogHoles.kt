package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.LogPaging
import casa.nerds.lookout.integrations.StoredLine
import java.time.Duration
import java.time.Instant

/** The read of the lines missing at the marker [seq], on its way, or [failed]. */
data class HoleRead(val seq: Long, val failed: ReadFailure? = null)

/** What the marker of skipped lines says of them, and whether a tap reads them. */
sealed interface HoleLook {
  /** A tap reads them. */
  data object Open : HoleLook

  data object Reading : HoleLook

  /** They could not be read: a tap asks again. */
  data class Failed(val failure: ReadFailure) : HoleLook

  /** The node gives no more of them. */
  data object Gone : HoleLook

  /** The node gives no more of them, and a tap asks the log store [store]. */
  data class Stored(val store: String) : HoleLook

  /** Neither the node nor the log store [store] has them. */
  data class Unstored(val store: String) : HoleLook

  /** The log holds as many lines as it can, or they are out of a read's reach. */
  data object Full : HoleLook
}

/**
 * The markers of skipped lines a read can still fill, by [LogLine.seq]: the last of each stream,
 * as the kubelet gives the newest lines of the run a container is in. One before a restart, or of
 * a pod that is gone, is left out: it only says that lines were skipped.
 */
internal fun LogsUiState.holes(): Map<Long, HoleLook> {
  val markers = lines.filter { it.marker != null }
  val last = markers.filterIndexed { i, m -> m.marker == LogMarker.Skipped && markers.subList(i + 1, markers.size).none { it.endsHole(m) } }
  return last.associate { m ->
    val asked = reading?.takeIf { it.seq == m.seq }
    m.seq to
      when {
        asked != null -> asked.failed?.let(HoleLook::Failed) ?: HoleLook.Reading
        LogStream(m.source.orEmpty(), m.container).key in started ->
          when {
            store == null || lines.gapAt(m) == null -> HoleLook.Gone
            m.seq in unstored -> HoleLook.Unstored(store)
            lines.size >= ReadBack.MAX_LINES -> HoleLook.Full
            else -> HoleLook.Stored(store)
          }
        older == Older.CAP -> HoleLook.Full
        else -> HoleLook.Open
      }
  }
}

/** Whether this marker, after the [hole] of the same stream, puts its lines out of a read's reach. */
private fun LogLine.endsHole(hole: LogLine): Boolean {
  val m = marker ?: return false
  return source == hole.source && (container == null || container == hole.container) && (m.hole || m == LogMarker.Joined || m is LogMarker.Restarted || m is LogMarker.FromStore || m == LogMarker.Left(TailEnd.Deleted))
}

/** Paused, with the lines missing at the marker [seq] being read. */
internal fun LogsUiState.fillingHole(seq: Long): LogsUiState = paused().copy(older = Older.LOADING, reading = HoleRead(seq), error = if (older == Older.FAILED) null else error)

/** With what the [read] of one stream's hole gave; [streams] are the keys of all the streams read. */
internal fun LogsUiState.filled(read: ReadBackResult, streams: Collection<String>): LogsUiState {
  val all = started + read.started
  return copy(lines = read.lines, reading = null, started = all, older = if (read.older == Older.CAP) Older.CAP else if (all.containsAll(streams)) Older.START else Older.MORE)
}

/** The lines of a stream on both sides of a marker of skipped lines, [above] and [below] the closest. */
internal class Gap(val above: LogLine, val below: LogLine, private val near: List<LogLine>) {
  val from: Instant
    get() = above.instant!!

  val until: Instant
    get() = below.instant!!

  /** Whether [line] is one of those shown: a collector may keep its time cut to the millisecond. */
  fun shows(line: LogLine): Boolean = near.any { it.text == line.text && Duration.between(it.instant, line.instant).abs() < NEAR }

  companion object {
    val NEAR: Duration = Duration.ofSeconds(1)
  }
}

/** The gap at [marker], null when no line of its stream with a time is on one of its sides: nothing says from when to ask. */
internal fun List<LogLine>.gapAt(marker: LogLine): Gap? {
  val at = indexOfFirst { it.seq == marker.seq }
  if (at < 0) return null
  fun mine(l: LogLine) = l.marker == null && l.instant != null && (l.source == null || l.source == marker.source) && l.container == marker.container
  val above = subList(0, at).lastOrNull(::mine) ?: return null
  val below = subList(at + 1, size).firstOrNull(::mine) ?: return null
  val near = filter { l -> mine(l) && listOf(above, below).any { Duration.between(it.instant, l.instant).abs() < Gap.NEAR } }
  return Gap(above, below, near)
}

/** What a log store gave of a gap, oldest first, and whether that is all it has of it. */
internal class StoredGap(val lines: List<StoredLine>, val whole: Boolean)

/** Reads the [gap] from its newest line back, [room] lines at most; [page] answers the newest lines written in [start, before), newest first. */
internal suspend fun readStored(gap: Gap, room: Int, page: suspend (start: Instant, before: Instant) -> List<StoredLine>): StoredGap {
  var found = emptyList<StoredLine>()
  var before: Instant? = gap.until
  while (found.size < room) {
    val until = before?.takeIf { it > gap.from } ?: break
    val step = LogPaging.add(found, page(gap.from, until))
    found = step.lines
    before = step.before
  }
  return StoredGap(found.take(room).asReversed(), whole = found.size <= room && (before == null || before <= gap.from))
}

/**
 * With what the log store [store] had of the [gap] at the marker [seq] in its place, under a
 * marker that names it, or with the marker told as [HoleLook.Unstored]. The marker of skipped
 * lines stays before them when the store has more than was [read]. [interleaved] tells that the
 * log has lines of other sources too, so the lines go in by their time; [older] is what is past the oldest line.
 */
internal fun LogsUiState.storedIn(seq: Long, gap: Gap, read: StoredGap, store: String, interleaved: Boolean, older: Older): LogsUiState {
  val mark = lines.first { it.seq == seq }
  val found = read.lines.map { LogLine.stored(it, tagged = false).copy(source = gap.above.source, container = mark.container) }.filterNot(gap::shows)
  if (found.isEmpty()) return copy(reading = null, older = older, unstored = unstored + seq)
  val at = found.first().instant!!
  fun marker(m: LogMarker, before: Long) = LogMarker.line(mark.source.orEmpty(), m, at.minusNanos(before), mark.container)
  val put = listOfNotNull(if (read.whole) null else marker(LogMarker.Skipped, 2), marker(LogMarker.FromStore(store, found.size), 1)) + found
  return copy(lines = if (interleaved) LogLine.merge(listOf(lines.filter { it !== mark }, put)) else placed(lines, mark, null, put), reading = null, older = older)
}
