package casa.nerds.lookout.store

import android.content.SharedPreferences
import casa.nerds.lookout.kube.FleetGrouping
import casa.nerds.lookout.kube.FleetLayoutChoice
import casa.nerds.lookout.kube.FleetList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How the person looks at the machines of one cluster. [grouping] is null until they choose one
 * (the tab then picks, `Fleet.grouping`); [grid] draws a cell per machine in place of a row;
 * [poolLabel] is the node label that names the pools of this cluster, tried before the built-in
 * ones; [list] is null until they choose cards or rows (the tab then goes by the number of machines).
 */
data class MachinesView(val grouping: FleetGrouping? = null, val grid: Boolean = false, val poolLabel: String? = null, val list: FleetList? = null) {
  /** This view with [key] as the label of the pools: a new label hands the grouping back to the tab, which then groups by it. */
  fun withPoolLabel(key: String?): MachinesView = if (key == poolLabel) this else copy(poolLabel = key, grouping = null)

  /** Cards or rows as the person chose them: a grid is rows, also one chosen before [list] was kept. */
  val shownAs: FleetList?
    get() = list ?: FleetList.ROWS.takeIf { grid }

  /** How the machines are drawn, as the menu of the Machines tab and the cluster's page offer it. */
  val layout: FleetLayoutChoice
    get() = FleetLayoutChoice.of(shownAs, grid)

  /** This view drawn as [choice]: automatic gives the choice back to the number of machines. */
  fun withLayout(choice: FleetLayoutChoice): MachinesView =
    when (choice) {
      FleetLayoutChoice.AUTOMATIC -> copy(list = null, grid = false)
      FleetLayoutChoice.CARDS -> copy(list = FleetList.CARDS, grid = false)
      FleetLayoutChoice.ROWS -> copy(list = FleetList.ROWS, grid = false)
      FleetLayoutChoice.GRID -> copy(list = FleetList.ROWS, grid = true)
    }

  internal val stored: String
    get() = listOf(grouping?.name.orEmpty(), if (grid) "grid" else "", poolLabel.orEmpty(), list?.name.orEmpty()).joinToString(SEPARATOR)

  companion object {
    /** No label key holds a line break. */
    private const val SEPARATOR = "\n"

    internal fun read(stored: String): MachinesView {
      val parts = stored.split(SEPARATOR)
      return MachinesView(
        grouping = parts.getOrNull(0)?.let { name -> FleetGrouping.entries.firstOrNull { it.name == name } },
        grid = parts.getOrNull(1) == "grid",
        poolLabel = parts.getOrNull(2)?.takeIf { it.isNotEmpty() },
        list = parts.getOrNull(3)?.let { name -> FleetList.entries.firstOrNull { it.name == name } },
      )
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
