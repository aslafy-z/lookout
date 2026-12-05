package casa.nerds.lookout.store

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the owner set for the shell: the size of the terminal's text. */
class ShellSettings(context: Context) {
  private val prefs = context.getSharedPreferences("shell", Context.MODE_PRIVATE)

  private val _fontSize = MutableStateFlow(prefs.getInt(KEY_FONT, DEFAULT_FONT).coerceIn(MIN_FONT, MAX_FONT))

  /** The terminal's text size in sp, between [MIN_FONT] and [MAX_FONT]. */
  val fontSize: StateFlow<Int> = _fontSize.asStateFlow()

  /** Makes the terminal's text [by] sp larger, or smaller when negative, within the limits. */
  fun changeFontSize(by: Int) {
    val size = (_fontSize.value + by).coerceIn(MIN_FONT, MAX_FONT)
    prefs.edit().putInt(KEY_FONT, size).apply()
    _fontSize.value = size
  }

  companion object {
    const val MIN_FONT = 8
    const val MAX_FONT = 24
    private const val DEFAULT_FONT = 12
    private const val KEY_FONT = "font_size"
  }
}
