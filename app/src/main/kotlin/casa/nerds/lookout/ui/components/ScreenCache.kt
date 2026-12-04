package casa.nerds.lookout.ui.components

import java.util.concurrent.ConcurrentHashMap

/**
 * The last value each screen read, keyed by cluster and screen, for the life of the process,
 * so a screen opened again shows at once and refreshes behind it.
 */
class ScreenCache {
  private class Entry(val value: Any?, val at: Long)

  private val entries = ConcurrentHashMap<String, Entry>()

  @Suppress("UNCHECKED_CAST")
  fun <T> get(key: String): Pair<T, Long>? = entries[key]?.let { (it.value as T) to (System.currentTimeMillis() - it.at) }

  fun put(key: String, value: Any?) {
    entries[key] = Entry(value, System.currentTimeMillis())
  }

  companion object {
    /** A value younger than this is shown without reading again. */
    const val FRESH_MS = 30_000L
  }
}
