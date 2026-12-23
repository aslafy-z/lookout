package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.data.ReadFailure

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
        LogStream(m.source.orEmpty(), m.container).key in started -> HoleLook.Gone
        older == Older.CAP -> HoleLook.Full
        else -> HoleLook.Open
      }
  }
}

/** Whether this marker, after the [hole] of the same stream, puts its lines out of a read's reach. */
private fun LogLine.endsHole(hole: LogLine): Boolean {
  val m = marker ?: return false
  return source == hole.source && (container == null || container == hole.container) && (m.hole || m == LogMarker.Joined || m is LogMarker.Restarted || m == LogMarker.Left(TailEnd.Deleted))
}

/** Paused, with the lines missing at the marker [seq] being read. */
internal fun LogsUiState.fillingHole(seq: Long): LogsUiState = paused().copy(older = Older.LOADING, reading = HoleRead(seq), error = if (older == Older.FAILED) null else error)

/** With what the [read] of one stream's hole gave; [streams] are the keys of all the streams read. */
internal fun LogsUiState.filled(read: ReadBackResult, streams: Collection<String>): LogsUiState {
  val all = started + read.started
  return copy(lines = read.lines, reading = null, started = all, older = if (read.older == Older.CAP) Older.CAP else if (all.containsAll(streams)) Older.START else Older.MORE)
}
