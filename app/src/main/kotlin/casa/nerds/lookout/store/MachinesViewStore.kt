package casa.nerds.lookout.store

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How the person looks at the machines of one cluster: [grid] draws a cell per machine in place
 * of a row, and [poolLabel] is the node label that names the pools of this cluster, tried before
 * the built-in ones.
 */
data class MachinesView(val grid: Boolean = false, val poolLabel: String? = null) {
  internal val stored: String
    get() = listOf(if (grid) "grid" else "", poolLabel.orEmpty()).joinToString(SEPARATOR)

  companion object {
    /** No label key holds a line break. */
    private const val SEPARATOR = "\n"

    internal fun read(stored: String): MachinesView {
      val parts = stored.split(SEPARATOR)
      return MachinesView(grid = parts.getOrNull(0) == "grid", poolLabel = parts.getOrNull(1)?.takeIf { it.isNotEmpty() })
    }
  }
}

/** The [MachinesView] of each cluster, by its key. They stay on the device. */
class MachinesViewStore(private val prefs: SharedPreferences) {
  private val _views = MutableStateFlow(prefs.all.mapNotNull { (cluster, text) -> (text as? String)?.let { cluster to MachinesView.read(it) } }.toMap())
  val views: StateFlow<Map<String, MachinesView>> = _views.asStateFlow()

  fun of(cluster: String): MachinesView = _views.value[cluster] ?: MachinesView()

  fun change(cluster: String, change: (MachinesView) -> MachinesView) {
    val next = change(of(cluster))
    val kept = next != MachinesView()
    _views.value = if (kept) _views.value + (cluster to next) else _views.value - cluster
    prefs.edit().apply { if (kept) putString(cluster, next.stored) else remove(cluster) }.apply()
  }

  /** Drops what was kept for clusters that are gone. */
  fun forget(clusters: Collection<String>) {
    _views.value -= clusters.toSet()
    prefs.edit().apply { clusters.forEach(::remove) }.apply()
  }
}
