package casa.nerds.lookout.store

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The introduction: shown once, to an install that holds no cluster yet, and again when asked
 * for in Settings. [markDone] keeps the fact that it was seen.
 */
class Onboarding(done: Boolean, private val markDone: () -> Unit) {

  // Null until the stored clusters are read: an install that already has one never sees it.
  private val _showing = MutableStateFlow(if (done) false else null)
  val showing: StateFlow<Boolean?> = _showing.asStateFlow()

  /** Whether it was opened from Settings: closing it then goes back there. */
  var replaying = false
    private set

  /** Settles a first start, once the stored clusters are read. */
  fun decide(hasClusters: Boolean) {
    if (_showing.value != null) return
    if (hasClusters) finish() else _showing.value = true
  }

  fun replay() {
    replaying = true
    _showing.value = true
  }

  fun finish() {
    markDone()
    replaying = false
    _showing.value = false
  }

  companion object {
    private const val KEY_DONE = "done"

    fun of(context: Context): Onboarding {
      val prefs = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)
      return Onboarding(prefs.getBoolean(KEY_DONE, false)) { prefs.edit().putBoolean(KEY_DONE, true).apply() }
    }
  }
}
