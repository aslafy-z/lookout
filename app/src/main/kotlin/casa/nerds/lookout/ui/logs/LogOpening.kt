package casa.nerds.lookout.ui.logs

/**
 * How every live log opens: on the newest lines of each source, bounded and drawn in one batch at
 * the newest end, then its live lines as they come. A pod's log reads them apart (the API server
 * takes `tailLines`), as does a Talos log (a service's last [TAIL] lines, the kernel's whole
 * buffer) beside the stream of its new lines ([LiveTail]).
 */
object LogOpening {
  /** The newest lines a source opens on: a few screens back, read in about half a second over a slow link. */
  const val TAIL = 500

  /**
   * The last lines a Talos service's stream of new lines starts with, which its read holds too: up
   * to this many lines written between the two calls are neither lost nor shown twice.
   */
  const val OVERLAP = 100

  /** The most lines a log keeps: the newest, of every source. */
  const val MAX_LINES = 2_000

  /** The newest lines asked of each of [sources]: as many as the log keeps of them all, so none of a source's lines are all cut. */
  fun tailOf(sources: Int): Int = if (sources > 1) (MAX_LINES / sources).coerceAtMost(TAIL) else TAIL
}
