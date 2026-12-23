package casa.nerds.lookout.store

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app lock: when on, Lookout starts locked and locks again when it comes back after
 * [delayMs] away. Trips the app makes itself (a file picker, the unlock prompt) do not count,
 * up to [ownTripLimit].
 */
class AppLock(context: Context) {
  private val prefs = context.getSharedPreferences("lock", Context.MODE_PRIVATE)

  private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
  val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

  private val _delayMs = MutableStateFlow(prefs.getLong(KEY_DELAY, DEFAULT_DELAY))
  val delayMs: StateFlow<Long> = _delayMs.asStateFlow()

  // A new process (a cold start, the phone rebooted) starts locked.
  private val _locked = MutableStateFlow(_enabled.value)
  val locked: StateFlow<Boolean> = _locked.asStateFlow()

  private val _asks = MutableStateFlow(0)

  /** Counts the returns that find the app locked: the lock screen asks again at each, even when it never left the screen. */
  val asks: StateFlow<Int> = _asks.asStateFlow()

  private var leftAt: Long? = null
  private val trips = OwnTrips()

  fun setEnabled(on: Boolean) {
    prefs.edit().putBoolean(KEY_ENABLED, on).apply()
    _enabled.value = on
    if (!on) _locked.value = false
  }

  fun setDelay(ms: Long) {
    prefs.edit().putLong(KEY_DELAY, ms).apply()
    _delayMs.value = ms
  }

  /** The app is about to leave for a screen of its own (a picker, a prompt): no lock on return. */
  fun ownTrip() = trips.announce()

  /** The prompt announced with [ownTrip] answered; [confirmed] when the owner proved to be there. */
  fun tripOver(confirmed: Boolean) = trips.over(confirmed)

  /** Something covers the app without taking it off the screen yet. */
  fun onCovered() = trips.onCovered()

  /** The app has the screen to itself again. */
  fun onUncovered() = trips.onUncovered()

  fun onLeave() {
    leftAt = SystemClock.elapsedRealtime()
    trips.onLeave()
  }

  fun onReturn() {
    val away = leftAt?.let { SystemClock.elapsedRealtime() - it }
    leftAt = null
    val own = trips.onReturn(away ?: 0, ownTripLimit(_delayMs.value))
    val next = LockReturn.after(_enabled.value, _locked.value, away, _delayMs.value, own)
    _locked.value = next.locked
    if (next.ask) _asks.value++
  }

  fun unlocked() {
    _locked.value = false
  }

  companion object {
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DELAY = "delay"
    const val DEFAULT_DELAY = 60_000L
    val DELAYS = listOf(0L, 60_000L, 300_000L, 900_000L)
    private const val MIN_OWN_TRIP = 300_000L

    /** How long a trip of the app's own stays excused: the lock delay, and never under five minutes. */
    internal fun ownTripLimit(delayMs: Long): Long = maxOf(delayMs, MIN_OWN_TRIP)
  }
}

/** What coming back does: whether the app is locked after it, and whether the lock screen asks again. */
internal data class LockReturn(val locked: Boolean, val ask: Boolean) {
  companion object {
    /**
     * A return after [awayMs] away ([ownTrip] when it ends a trip of the app's own, such as the
     * PIN screen of the unlock prompt). A real return to a locked app asks again; one from the
     * app's own prompt never does, or a cancelled PIN would bring the prompt straight back.
     */
    fun after(enabled: Boolean, locked: Boolean, awayMs: Long?, delayMs: Long, ownTrip: Boolean): LockReturn {
      if (ownTrip) return LockReturn(locked, ask = false)
      val now = locked || (enabled && awayMs != null && awayMs >= delayMs)
      return LockReturn(now, ask = now && awayMs != null)
    }
  }
}

/**
 * The trips the app makes itself. One is announced before it starts and excuses the absence
 * that follows, once, when that absence is no longer than the limit given on return. A prompt
 * the system draws over the app never takes the app off the screen: it ends with [over], and a
 * share sheet closed there with [onUncovered], so neither excuses a later absence.
 */
internal class OwnTrips {
  private var announced = false
  private var covered = false
  private var away = false

  fun announce() {
    announced = true
  }

  /** The prompt answered. Unless [confirmed], an absence that began under it is not excused: the owner left. */
  fun over(confirmed: Boolean) {
    announced = false
    if (!confirmed) away = false
  }

  fun onCovered() {
    covered = true
  }

  /** Back from under what covered the app, which never left the screen: the trip is over. One announced since the app came to the front has yet to start. */
  fun onUncovered() {
    if (covered) announced = false
    covered = false
  }

  fun onLeave() {
    away = announced
    announced = false
  }

  /** Whether the absence of [awayMs] that just ended was a trip of the app's own, no longer than [limitMs]. */
  fun onReturn(awayMs: Long, limitMs: Long): Boolean = (away && awayMs <= limitMs).also { away = false }
}
