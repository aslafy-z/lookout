package casa.nerds.lookout.ui.logs

import java.time.Instant

/**
 * An event in the flow of a log, not a line a source wrote: a pod that starts streaming, one that
 * stops (and why), a container that stops or restarts, a replay shown whole, lines left out after a reconnect, or read from a log store. It sits
 * among the lines at its time, in the pod's color, and is left out of what is copied or shared.
 */
sealed interface LogMarker {
  data object Joined : LogMarker

  data class Left(val end: TailEnd) : LogMarker

  data class Restarted(val attempt: Int) : LogMarker

  /** A Talos service's replay after a reconnect that did not hold the last lines shown: the lines after it may repeat some above. */
  data object Replayed : LogMarker

  /** A pod's log opened again past its last line shown: the lines between it and the ones after this were left out, or the node no longer has them. */
  data object Skipped : LogMarker

  /** The [count] lines after it were skipped, and come from the log store [store]. */
  data class FromStore(val store: String, val count: Int) : LogMarker

  /** The log store [store] has no line of the pod from here on, though the pod wrote some ([StoreLag]). */
  data class StoreEnds(val store: String) : LogMarker

  /** Whether lines of the source may be missing here, which a read back looks for. */
  val hole: Boolean
    get() = this == Skipped || this == Replayed

  companion object {
    /** [marker] of [pod] at [at], as a line of the log, so it takes its place among them; of its [container] when it is of one. */
    fun line(pod: String, marker: LogMarker, at: Instant, container: String? = null): LogLine = LogLine(LogLine.clock(at), "", at, source = pod, marker = marker, container = container)

    /**
     * The [LogLine.seq] of the newest restart marker of each pod and container among [lines]: the
     * kubelet keeps one run before each container, the one that ended at that restart.
     */
    fun newestRestarts(lines: List<LogLine>): Set<Long> =
      lines.filter { it.marker is Restarted }.groupBy { it.source to it.container }.values.mapTo(HashSet()) { same -> same.maxBy { (it.marker as Restarted).attempt }.seq }
  }
}
