package casa.nerds.lookout.store

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the owner set for every log: whether a long line wraps. */
class LogSettings(private val prefs: SharedPreferences) {
  constructor(context: Context) : this(context.getSharedPreferences("logs", Context.MODE_PRIVATE))

  private val _wrap = MutableStateFlow(prefs.getBoolean(KEY_WRAP, true))

  /** On, a long line wraps to the width of the log; off, each line keeps one row and the lines scroll sideways together. */
  val wrap: StateFlow<Boolean> = _wrap.asStateFlow()

  fun setWrap(on: Boolean) {
    prefs.edit().putBoolean(KEY_WRAP, on).apply()
    _wrap.value = on
  }

  private companion object {
    const val KEY_WRAP = "wrap"
  }
}
