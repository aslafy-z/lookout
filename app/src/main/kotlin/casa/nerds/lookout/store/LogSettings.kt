package casa.nerds.lookout.store

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the owner set for every log: whether a line shows the colors its escape codes ask for, and whether a long line wraps. */
class LogSettings(private val prefs: SharedPreferences) {
  constructor(context: Context) : this(context.getSharedPreferences("logs", Context.MODE_PRIVATE))

  private val _colors = MutableStateFlow(prefs.getBoolean(KEY_COLORS, true))

  /** On, a line takes the colors and styles of its SGR codes; off, it is plain one-color text. Either way it shows no code. */
  val colors: StateFlow<Boolean> = _colors.asStateFlow()

  fun setColors(on: Boolean) {
    prefs.edit().putBoolean(KEY_COLORS, on).apply()
    _colors.value = on
  }

  private val _wrap = MutableStateFlow(prefs.getBoolean(KEY_WRAP, true))

  /** On, a long line wraps to the width of the log; off, each line keeps one row and the lines scroll sideways together. */
  val wrap: StateFlow<Boolean> = _wrap.asStateFlow()

  fun setWrap(on: Boolean) {
    prefs.edit().putBoolean(KEY_WRAP, on).apply()
    _wrap.value = on
  }

  private companion object {
    const val KEY_COLORS = "ansi_colors"
    const val KEY_WRAP = "wrap"
  }
}
