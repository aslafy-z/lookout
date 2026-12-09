package casa.nerds.lookout.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import androidx.navigation3.runtime.NavKey

/**
 * What a page may know of the pane it is drawn in. On a phone it is the default: one pane,
 * nothing selected.
 *
 * [panes]: the window shows two panes, so a page may be far wider than a phone.
 * [beside]: the page is a list with a pane beside it, which shows what a row opens: the row need
 * not repeat it.
 * [compact]: the pane is a narrow list, which draws a glyph, a name and one count a row.
 * [selected]: the page open beside the list, as its key prints; the list marks its row.
 * [atRest]: the page was opened by the layout, not by the person: there is nothing to go back to.
 * [span]: where the pane starts and ends across the window; null on a phone, where a page is the window.
 * [clusterInRail]: the rail names the cluster and holds Settings, so no page does.
 */
data class PaneInfo(val panes: Boolean = false, val beside: Boolean = false, val compact: Boolean = false, val selected: String? = null, val atRest: Boolean = false, val span: Pair<Dp, Dp>? = null, val clusterInRail: Boolean = false)

val LocalPane = compositionLocalOf { PaneInfo() }

/** The controls of the dock a page is drawn in, or of the window it took from the dock ([expanded]); null on any other page. */
class DockControls(val expanded: Boolean, val onExpand: () -> Unit, val onRestore: () -> Unit, val onStrip: () -> Unit, val onClose: () -> Unit)

val LocalDock = compositionLocalOf<DockControls?> { null }

/** Where a list tells what the pane beside it shows while nothing is open: null where there is no such pane. */
class RestOffers(val slot: String, val offer: (slot: String, target: NavKey?) -> Unit)

val LocalRestOffers = staticCompositionLocalOf<RestOffers?> { null }

/**
 * A list names the page that fills the pane beside it while the person has opened nothing: its
 * first row that needs a look. With no row to name once it has read ([settled]: an empty list, a
 * cluster that does not answer), it is the page of the cluster in use, which says why and where
 * its access is fixed. Nothing while the list still reads.
 */
@Composable
fun OfferRest(target: NavKey?, settled: Boolean) {
  val offers = LocalRestOffers.current ?: return
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value?.key
  val shown = target ?: cluster?.takeIf { settled }?.let(::ClusterKey)
  DisposableEffect(offers, shown) {
    offers.offer(offers.slot, shown)
    onDispose {}
  }
}

/** Whether the row that opens [target] is the one whose page shows beside the list. */
@Composable fun isSelected(target: NavKey?): Boolean = target != null && LocalPane.current.selected == target.toString()
