package casa.nerds.lookout.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.store.StoredCluster
import androidx.navigation3.runtime.NavKey
import kotlinx.coroutines.delay

/**
 * What a page may know of the pane it is drawn in. On a phone it is the default: one pane,
 * nothing selected.
 *
 * [large]: the window is larger than a phone (two panes, or one pane wider than a phone), so a
 * page may be far wider than a phone.
 * [beside]: the page is a list with a pane beside it, which shows what a row opens: the row need
 * not repeat it.
 * [compact]: the pane is a narrow list, which draws a glyph, a name and one count a row.
 * [selected]: the page open beside the list and what it is about ([subjectOf]), as their keys print; the list marks the row of either.
 * [atRest]: the page was opened by the layout, not by the person: there is nothing to go back to.
 * [span]: where the pane starts and ends across the window; null on a phone, where a page is the window.
 * [clusterInRail]: the rail names the cluster and holds Settings, so no page does.
 * [overDock]: an open dock takes the foot of the window under the pane, which has less height.
 * [fold]: where a vertical fold the panes part on starts and ends across the window, as [span]; a sheet keeps to one side.
 * [book]: that fold stands at an angle (a book posture): what covers the window keeps to one side too.
 */
data class PaneInfo(val large: Boolean = false, val beside: Boolean = false, val compact: Boolean = false, val selected: List<String> = emptyList(), val atRest: Boolean = false, val span: Pair<Dp, Dp>? = null, val clusterInRail: Boolean = false, val overDock: Boolean = false, val fold: Pair<Dp, Dp>? = null, val book: Boolean = false)

val LocalPane = compositionLocalOf { PaneInfo() }

/**
 * The controls of the dock a page is drawn in, or of the window it took from the dock
 * ([expanded]); null on any other page. [handle] goes on the dock's header row: a drag there sets
 * the dock's height.
 */
class DockControls(val expanded: Boolean, val onExpand: () -> Unit, val onRestore: () -> Unit, val onStrip: () -> Unit, val onClose: () -> Unit, val handle: Modifier = Modifier) {
  /** These controls, the dock's header dragged through [handle]. */
  fun withHandle(handle: Modifier) = DockControls(expanded, onExpand, onRestore, onStrip, onClose, handle)
}

val LocalDock = compositionLocalOf<DockControls?> { null }

/**
 * Where a list tells what the pane beside it shows while nothing is open, for the cluster in use:
 * null where there is no such pane. [shown] is what it shows now.
 */
class RestOffers(val slot: String, val shown: (cluster: String?) -> NavKey?, val offer: (cluster: String?, target: NavKey?) -> Unit)

val LocalRestOffers = staticCompositionLocalOf<RestOffers?> { null }

/**
 * A list names the page that fills the pane beside it while the person has opened nothing, among
 * its [rows], best first. With no row to name once it has read ([settled]: an empty list, a
 * cluster that does not answer), it is the page of the cluster in use, which says why and where
 * its access is fixed. Nothing while the list first reads; while it reads again, what it showed.
 * A page shown keeps its place while it is still a row, and gives way to another only after a
 * pause, so a list that changes as it is typed in or as events come does not turn the pane over
 * at each change.
 *
 * [of] is the key of the cluster the rows are of: right after a switch a list still holds the
 * rows of the cluster before, and offers nothing until it holds the new one's. The rows are built
 * ([rows], again when [keys] change) only where a pane beside the list shows them: never on a phone.
 */
@Composable
fun OfferRest(of: String?, settled: Boolean, vararg keys: Any?, rows: () -> List<NavKey>) {
  val offers = LocalRestOffers.current ?: return
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value?.key
  if (of != cluster) return
  val built = remember(*keys) { rows() }
  val shown = offers.shown(cluster)
  val next = remember(shown, built, settled, cluster) { restNext(shown, built, settled, cluster) }
  LaunchedEffect(offers, cluster, next) {
    if (next == shown) return@LaunchedEffect
    if (shown != null) delay(REST_SETTLE_MS)
    offers.offer(cluster, next)
  }
}

/**
 * Whether the person opened the page [pane] shows: not the layout, at rest beside a list, nor the
 * first screen after an update, which has it [reopened]. A Secret is read only on such a page.
 */
@Suppress("UNUSED_PARAMETER")
fun openedByTap(pane: PaneInfo, reopened: Boolean): Boolean = true

/**
 * The page shown at rest among [rows], best first: [shown] while it is still a row, else the
 * first. A page that reads a Secret never is ([readsSecret]): it would be read without a tap.
 */
fun restPick(shown: NavKey?, rows: List<NavKey>): NavKey? {
  val open = rows.filterNot(::readsSecret)
  return shown?.takeIf { it in open } ?: open.firstOrNull()
}

/**
 * What the pane beside a list shows at rest, [shown] now: the row [restPick] names; with none,
 * the page of [cluster] once the list [settled], else [shown] while the list reads.
 */
fun restNext(shown: NavKey?, rows: List<NavKey>, settled: Boolean, cluster: String?): NavKey? =
  restPick(shown, rows) ?: if (settled) cluster?.let(::ClusterKey) else shown

/** How long a page at rest stays after its list stopped naming it. */
private const val REST_SETTLE_MS = 1_500L

/** Whether the row that opens [target] is the one whose page shows beside the list. */
@Composable fun isSelected(target: NavKey?): Boolean = target != null && target.toString() in LocalPane.current.selected

/**
 * Switches to another cluster, as the cluster switchers do. In two panes a shell open beside the
 * list would close with the switch: the person is asked first. Provided by the app around its
 * whole navigation, the rail included: a switcher composed without it is a fault.
 */
val LocalClusterSwitch = staticCompositionLocalOf<(StoredCluster) -> Unit> { error("No cluster switch provided") }
