package casa.nerds.lookout.store

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app lock: when on, Lookout starts locked and locks again when it comes back after
 * [delayMs] away. Trips the app makes itself (a file picker, the unlock prompt) do not count.
 */
class AppLock(context: Context) {
  private val prefs = context.getSharedPreferences("lock", Context.MODE_PRIVATE)

  private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
  val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

  private val _delayMs = MutableStateFlow(prefs.getLong(KEY_DELAY, DEFAULT_DELAY))
  val delayMs: StateFlow<Long> = _delayMs.asStateFlow()

  private val _suggestionDismissed = MutableStateFlow(prefs.getBoolean(KEY_DISMISSED, false))

  /** Whether Now still suggests turning the lock on. */
  val suggestionDismissed: StateFlow<Boolean> = _suggestionDismissed.asStateFlow()

  // A new process (a cold start, the phone rebooted) starts locked.
  private val _locked = MutableStateFlow(_enabled.value)
  val locked: StateFlow<Boolean> = _locked.asStateFlow()

  private var leftAt: Long? = null
  private var ownTrip = false

  fun setEnabled(on: Boolean) {
    prefs.edit().putBoolean(KEY_ENABLED, on).apply()
    _enabled.value = on
    if (!on) _locked.value = false
  }

  fun setDelay(ms: Long) {
    prefs.edit().putLong(KEY_DELAY, ms).apply()
    _delayMs.value = ms
  }

  fun dismissSuggestion() {
    prefs.edit().putBoolean(KEY_DISMISSED, true).apply()
    _suggestionDismissed.value = true
  }

  /** The app is about to leave for a screen of its own (a picker, a prompt): no lock on return. */
  fun ownTrip() {
    ownTrip = true
  }

  fun onLeave() {
    leftAt = SystemClock.elapsedRealtime()
  }

  fun onReturn() {
    val away = leftAt?.let { SystemClock.elapsedRealtime() - it }
    leftAt = null
    if (ownTrip) {
      ownTrip = false
      return
    }
    if (_enabled.value && away != null && away >= _delayMs.value) _locked.value = true
  }

  fun unlocked() {
    _locked.value = false
  }

  companion object {
    private const val KEY_ENABLED = "enabled"
    private const val KEY_DELAY = "delay"
    private const val KEY_DISMISSED = "suggestion-dismissed"
    const val DEFAULT_DELAY = 60_000L
    val DELAYS = listOf(0L, 60_000L, 300_000L, 900_000L)
  }
}
