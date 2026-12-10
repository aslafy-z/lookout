package casa.nerds.lookout.store

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the owner set for every log: whether a line shows the colors its escape codes ask for. */
class LogSettings(context: Context) {
  private val prefs = context.getSharedPreferences("logs", Context.MODE_PRIVATE)

  private val _colors = MutableStateFlow(prefs.getBoolean(KEY_COLORS, true))

  /** On, a line takes the colors and styles of its SGR codes; off, it is plain one-color text. Either way it shows no code. */
  val colors: StateFlow<Boolean> = _colors.asStateFlow()

  fun setColors(on: Boolean) {
    prefs.edit().putBoolean(KEY_COLORS, on).apply()
    _colors.value = on
  }

  private companion object {
    const val KEY_COLORS = "ansi_colors"
  }
}
