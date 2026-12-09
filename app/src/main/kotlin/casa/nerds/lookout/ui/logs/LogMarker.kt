package casa.nerds.lookout.ui.logs

import java.time.Instant

/**
 * An event in the flow of a log, not a line a source wrote: a pod that starts streaming, one that
 * stops (and why), a container that restarts, a replay shown whole after a reconnect. It sits
 * among the lines at its time, in the pod's color, and is left out of what is copied or shared.
 */
sealed interface LogMarker {
  data object Joined : LogMarker

  data class Left(val end: TailEnd) : LogMarker

  data class Restarted(val attempt: Int) : LogMarker

  /** A Talos service's replay after a reconnect that did not hold the last lines shown: the lines after it may repeat some above. */
  data object Replayed : LogMarker

  companion object {
    /** [marker] of [pod] at [at], as a line of the log, so it takes its place among them. */
    fun line(pod: String, marker: LogMarker, at: Instant): LogLine = LogLine(LogLine.clock(at), "", at, source = pod, marker = marker)
  }
}
