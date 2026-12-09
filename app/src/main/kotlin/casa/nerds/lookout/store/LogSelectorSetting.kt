package casa.nerds.lookout.store

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How a log picks its pods and containers: the variants of the design exploration of issue #129. */
enum class LogSelector(val stored: String) {
  /** Chips as filters: All containers, a chip per container, a chip per pod. */
  CHIPS("chips"),

  /** One row of tabs, one per pod and container, and the log swiped between them. */
  TABS("tabs"),

  /** Two rows of tabs: pods (swiped), then containers, each with All. */
  TWO_LEVEL("two-level"),

  /** Container tabs, pod chips as filters. */
  HYBRID("hybrid");

  companion object {
    fun of(stored: String?): LogSelector = entries.firstOrNull { it.stored == stored } ?: CHIPS
  }
}

/** The log selector variant picked in Settings, to try each on a device. */
class LogSelectorSetting(context: Context) {
  private val prefs = context.getSharedPreferences("log_selector", Context.MODE_PRIVATE)
  private val _selector = MutableStateFlow(LogSelector.of(prefs.getString(KEY, null)))
  val selector: StateFlow<LogSelector> = _selector.asStateFlow()

  fun set(selector: LogSelector) {
    prefs.edit().putString(KEY, selector.stored).apply()
    _selector.value = selector
  }

  private companion object {
    const val KEY = "selector"
  }
}
