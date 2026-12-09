package casa.nerds.lookout.ui.logs

import java.time.Instant

/**
 * An event in the flow of a merged log, not a line a pod wrote: a pod that starts streaming, one
 * that stops (and why), a container that restarts. It sits among the lines at its time, in the
 * pod's color, and is left out of what is copied or shared.
 */
sealed interface LogMarker {
  data object Joined : LogMarker

  data class Left(val end: TailEnd) : LogMarker

  data class Restarted(val attempt: Int) : LogMarker

  companion object {
    /** [marker] of [pod] at [at], as a line of the log, so it takes its place among them. */
    fun line(pod: String, marker: LogMarker, at: Instant): LogLine = LogLine(LogLine.clock(at), "", at, source = pod, marker = marker)
  }
}
