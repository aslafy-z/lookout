package casa.nerds.lookout.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.NavKey

/**
 * What the person did to the panes, kept while the window is resized, folded or turned: the list
 * width they dragged to, for the page it was dragged beside ([held]), and the dock's height
 * ([dockFraction] of the pane area), strip and whole-window states.
 */
@Stable
class PaneState(held: Pair<String, ListAnchor>? = null, dockFraction: Float? = null, dockStrip: Boolean = false, dockExpanded: Boolean = false, dockLog: String? = null) {
  /** The anchor the person chose, and the page (as its key prints) it holds beside. */
  var held by mutableStateOf(held)
  /** The share of the height the person dragged the dock to; null until they do: it opens at [casa.nerds.lookout.navigation.dockFraction]. */
  var dockFraction by mutableStateOf(dockFraction)
  var dockStrip by mutableStateOf(dockStrip)
  var dockExpanded by mutableStateOf(dockExpanded)

  /** The log on top of the stack, as its key prints, that the strip and whole-window states are of. */
  var dockLog: String? = dockLog
    private set

  /** The width of the list as drawn, in pixels; negative before its first frame. */
  val listWidth = Animatable(-1f)

  /** The anchor the list is at or heading to. */
  var anchor by mutableStateOf(ListAnchor.FULL)

  /** The tab the pager shows: its list names what the right pane shows at rest. */
  var tab by mutableStateOf(TopLevel.NOW)

  /** The cluster in use: what a list offers at rest is its own. */
  var cluster by mutableStateOf<String?>(null)

  /** What each list offers for the pane beside it, by cluster and slot ([restKey]). */
  val rest = mutableStateMapOf<String, NavKey>()

  /** What the list of [slot] offers for the cluster in use. */
  fun resting(slot: String): NavKey? = rest[restKey(cluster, slot)]

  /** The anchor of the list beside [page] in [screen]: the one held for that page, else where the list goes by itself. */
  fun anchorFor(screen: LargeScreen, page: String, wantsWidth: Boolean): ListAnchor =
    held?.takeIf { it.first == page && it.second in screen.anchors }?.second ?: screen.restingAnchor(wantsWidth)

  /** The person let the list go at [anchor] beside [page]; the anchor it goes to by itself holds nothing. */
  fun hold(screen: LargeScreen, page: String, wantsWidth: Boolean, anchor: ListAnchor) {
    held = if (anchor == screen.restingAnchor(wantsWidth)) null else page to anchor
  }

  /** A row of a narrowed list opens [target]: the list keeps its width beside it. */
  fun keepNarrowFor(target: NavKey) {
    if (anchor == ListAnchor.COMPACT || anchor == ListAnchor.FOLDED) held = target.toString() to anchor
  }

  /** Where the list of [slot] offers the page that shows beside it at rest. */
  fun offers(slot: String) =
    RestOffers(slot, shown = { cluster -> rest[restKey(cluster, slot)] }) { cluster, target ->
      val at = restKey(cluster, slot)
      if (target == null) rest.remove(at) else rest[at] = target
    }

  /**
   * [log] (as its key prints, null for none) is on top of the stack: another log, or none, opens
   * docked; the same one, after a resize or a restart of the process, stays as it was left.
   */
  fun dockShows(log: String?) {
    if (log == dockLog) return
    dockLog = log
    dockStrip = false
    dockExpanded = false
  }

  companion object {
    /** The slot of the list [key] shows: each tab has its own. */
    fun restSlot(list: NavKey, tab: TopLevel): String = if (list == Tabs) "tab:${tab.name}" else list.toString()

    /** Where the offer of [slot] for [cluster] is kept: a list never offers another cluster's page. */
    fun restKey(cluster: String?, slot: String): String = "$cluster/$slot"

    val Saver: Saver<PaneState, Any> =
      listSaver(
        save = { listOf(it.held?.first, it.held?.second?.name, it.dockFraction, it.dockStrip, it.dockExpanded, it.dockLog) },
        restore = {
          val page = it[0] as String?
          val anchor = (it[1] as String?)?.let(ListAnchor::valueOf)
          PaneState(if (page != null && anchor != null) page to anchor else null, it[2] as Float?, it[3] as Boolean, it[4] as Boolean, it[5] as String?)
        },
      )
  }
}
