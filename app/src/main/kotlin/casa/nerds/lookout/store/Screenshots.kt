package casa.nerds.lookout.store

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether a page that shows credentials can be in a screenshot: never, unless the owner allows
 * them all in Settings, or the next one. That one ends when it is taken, when no credential
 * shows any more, or after [ONCE_MS]. Touched on the main thread only.
 */
class Screenshots(private val prefs: SharedPreferences) {
  constructor(context: Context) : this(context.getSharedPreferences("screenshots", Context.MODE_PRIVATE))

  private val _always = MutableStateFlow(prefs.getBoolean(KEY_ALWAYS, false))

  /** What Settings says. */
  val always: StateFlow<Boolean> = _always.asStateFlow()

  private val _once = MutableStateFlow(false)

  /** The next screenshot is allowed. */
  val once: StateFlow<Boolean> = _once.asStateFlow()

  private val _secret = MutableStateFlow(emptyList<Any>())

  /** The parts of the screen that show credentials, the one on top last. */
  val secret: StateFlow<List<Any>> = _secret.asStateFlow()

  private val _refused = MutableStateFlow(false)

  /** A screenshot was tried and refused, and the owner has not answered yet. */
  val refused: StateFlow<Boolean> = _refused.asStateFlow()

  fun setAlways(on: Boolean) {
    prefs.edit().putBoolean(KEY_ALWAYS, on).apply()
    _always.value = on
    _once.value = false
    _refused.value = false
  }

  /** Nothing to allow once no credential shows: the next page asks for itself. */
  fun allowOnce() {
    _once.value = _secret.value.isNotEmpty()
    _refused.value = false
  }

  /** A screenshot was tried: it was the one allowed, or it was refused. */
  fun tried() {
    if (_once.value) onceOver() else _refused.value = !_always.value && _secret.value.isNotEmpty()
  }

  fun dismiss() {
    _refused.value = false
  }

  fun onceOver() {
    _once.value = false
  }

  fun shown(part: Any) {
    _secret.value += part
  }

  fun hidden(part: Any) {
    _secret.value -= part
    if (_secret.value.isEmpty()) {
      onceOver()
      dismiss()
    }
  }

  companion object {
    private const val KEY_ALWAYS = "always"

    /** Time to press the buttons, not to forget it. */
    const val ONCE_MS = 60_000L
  }
}
