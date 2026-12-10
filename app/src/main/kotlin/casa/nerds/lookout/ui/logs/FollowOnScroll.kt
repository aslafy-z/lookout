package casa.nerds.lookout.ui.logs

/** Why a live log stopped following: the reader scrolled away from the newest line, or pressed Pause. */
internal enum class PauseCause { SCROLLED, ASKED }

/** Whether the end of the reader's drag pauses the log: it was followed and the drag left the newest line. */
internal fun pausesOnDragEnd(follow: Boolean, awayFromNewest: Boolean): Boolean = follow && awayFromNewest

/**
 * Whether the reader's scroll, settled (a drag, or the fling after it), follows the log again: it
 * was paused by scrolling, can be followed ([following]: live, not a run before or a history), and
 * the list is at its newest line. A pause the reader asked for stays until Follow.
 */
internal fun followsOnSettle(follow: Boolean, cause: PauseCause?, following: Boolean, awayFromNewest: Boolean): Boolean =
  !follow && cause == PauseCause.SCROLLED && following && !awayFromNewest

/** The cause of a pause holds while the log is paused; a followed log has none. */
internal fun pauseCause(cause: PauseCause?, follow: Boolean): PauseCause? = cause.takeUnless { follow }

/**
 * The cause of the pause a jump to the oldest line leaves: a followed log pauses as a scroll
 * pauses it, so a scroll back to the newest line follows it again; a pause already there stays.
 */
internal fun pauseOnJump(follow: Boolean, cause: PauseCause?): PauseCause? = if (follow) PauseCause.SCROLLED else cause
