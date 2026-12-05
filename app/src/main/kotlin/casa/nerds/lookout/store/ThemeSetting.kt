package casa.nerds.lookout.store

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Which theme the app wears; [AUTO] follows the phone. */
enum class ThemeMode(val stored: String) {
  AUTO("auto"),
  LIGHT("light"),
  DARK("dark");

  fun isDark(systemDark: Boolean): Boolean =
    when (this) {
      AUTO -> systemDark
      LIGHT -> false
      DARK -> true
    }

  companion object {
    /** The mode saved as [stored]; a missing or unknown value follows the phone. */
    fun of(stored: String?): ThemeMode = entries.firstOrNull { it.stored == stored } ?: AUTO
  }
}

/**
 * The theme the owner chose. Read in the constructor so the first frame already has it. On
 * Android 12 and later the system is told as well: it then draws the splash screen and the
 * window in that theme before the app runs.
 */
class ThemeSetting(context: Context) {
  private val prefs = context.getSharedPreferences("theme", Context.MODE_PRIVATE)
  private val uiMode = context.getSystemService(UiModeManager::class.java)

  private val _mode = MutableStateFlow(ThemeMode.of(prefs.getString(KEY_MODE, null)))
  val mode: StateFlow<ThemeMode> = _mode.asStateFlow()

  init {
    tellSystem(_mode.value)
  }

  fun set(mode: ThemeMode) {
    prefs.edit().putString(KEY_MODE, mode.stored).apply()
    _mode.value = mode
    tellSystem(mode)
  }

  private fun tellSystem(mode: ThemeMode) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    uiMode.setApplicationNightMode(
      when (mode) {
        ThemeMode.AUTO -> UiModeManager.MODE_NIGHT_AUTO
        ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
        ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
      },
    )
  }

  private companion object {
    const val KEY_MODE = "mode"
  }
}
