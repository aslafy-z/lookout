package casa.nerds.lookout.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A container of one cluster, the unit a shell is unlocked for. */
data class ShellPlace(val cluster: String, val target: ExecTarget)

/**
 * The stretch during which one container's shell stays unlocked: the owner confirms once (an
 * operation [WriteGate.confirmed] opens the window), then runs commands there until the window
 * ends, after [IDLE_MS] without a command or output while the app is open, after
 * more than [AWAY_MS] with the app in the background, or when the app lock engages. Coming
 * back in time counts as activity. Another
 * container opens a window of its own, which ends this one. [clock] counts milliseconds and
 * never goes back.
 */
class ShellWindow(private val clock: () -> Long) {
  private val _open = MutableStateFlow<ShellPlace?>(null)

  /** The container unlocked now, if any. */
  val open: StateFlow<ShellPlace?> = _open.asStateFlow()

  private var activeAt = 0L
  private var leftAt: Long? = null

  /** The owner just confirmed for [place], in the operation [confirmed]; nothing opens once it ended. */
  internal fun open(place: ShellPlace, confirmed: Confirmed) {
    if (!confirmed.open) throw NotUnlockedException()
    activeAt = clock()
    _open.value = place
  }

  /** Whether [place] is unlocked still. */
  fun covers(place: ShellPlace): Boolean {
    expire()
    return _open.value == place
  }

  /** A command was sent or output came in: the idle time starts again. */
  fun active() {
    activeAt = clock()
  }

  /** Ends the window once it sat idle long enough, or once the app spent too long in the background without coming back. */
  fun expire() {
    if (_open.value == null) return
    val left = leftAt
    if (if (left != null) clock() - left > AWAY_MS else clock() - activeAt >= IDLE_MS) close()
  }

  fun onLeave() {
    expire()
    leftAt = clock()
  }

  fun onReturn() {
    expire()
    if (leftAt != null) active()
    leftAt = null
  }

  fun close() {
    _open.value = null
  }

  companion object {
    const val IDLE_MS = 10 * 60_000L
    const val AWAY_MS = 10 * 60_000L
  }
}
