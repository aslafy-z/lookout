package casa.nerds.lookout.navigation

import casa.nerds.lookout.kube.VeleroFiles
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.navigation3.runtime.NavKey

/** Where a screen goes on a window with room for two panes (a tablet, an unfolded foldable). */
enum class Pane {
  /** Picks what to open: it holds the left pane, with what it opened on the right. */
  LIST,

  /** Shows one thing: the right pane, beside the list it was opened from. */
  DETAIL,

  /** Needs the whole width (logs, a terminal): shown alone. */
  FULL,
}

/** The pane of the screen [key] opens. An object takes the pane of the screen it opens on. */
fun paneOf(key: NavKey): Pane =
  when (key) {
    Tabs,
    is SearchKey,
    AlertsKey,
    is AlertLinkKey,
    SilencesKey,
    ArgoAppsKey,
    HelmReleasesKey,
    SettingsKey,
    is TalosTypesKey,
    is TalosResourcesKey,
    TalosFleetTypesKey,
    is TalosFleetKey,
    is TalosFilesKey -> Pane.LIST
    is LogsKey,
    is ShellKey,
    is TalosLogKey -> Pane.FULL
    is VeleroFileKey -> if (key.file.target in VeleroFiles.LOGS) Pane.FULL else Pane.DETAIL
    is ObjectKey -> integrationScreen(key)?.let(::paneOf) ?: Pane.DETAIL
    else -> Pane.DETAIL
  }

/** Two panes: the index in the back stack of the list on the left, and of the screen on the right (null: nothing open yet). */
data class TwoPanes(val list: Int, val detail: Int?)

/**
 * How [stack] shows in two panes, or null when its top shows alone. The top goes on the right,
 * beside the nearest list under it; a list with no list under it holds the left pane, the right
 * one empty. One screen is never shown twice side by side.
 */
fun <T> twoPanes(stack: List<T>, pane: (T) -> Pane): TwoPanes? {
  val top = stack.lastIndex
  if (top < 0 || pane(stack[top]) == Pane.FULL) return null
  val list = (top - 1 downTo 0).firstOrNull { pane(stack[it]) == Pane.LIST }
  return when {
    list != null && stack[list] != stack[top] -> TwoPanes(list, top)
    pane(stack[top]) == Pane.LIST -> TwoPanes(top, null)
    else -> null
  }
}

/**
 * [owner] opens [target]. What stood above [owner] gives way: from the list on the left, the
 * right pane shows [target] alone; from the top of the stack, it is a push.
 */
fun MutableList<NavKey>.openFrom(owner: NavKey, target: NavKey) {
  val at = lastIndexOf(owner)
  if (at >= 0) while (lastIndex > at) removeAt(lastIndex)
  add(target)
}

/** [owner] closes, with what it opened; from the top of the stack, it is a pop. The root stays. */
fun MutableList<NavKey>.closeFrom(owner: NavKey) {
  val at = lastIndexOf(owner).takeIf { it >= 0 } ?: lastIndex
  while (size > maxOf(at, 1)) removeAt(lastIndex)
}

/** The narrowest width a phone screen is laid out for. */
private val PHONE_WIDTH = 360.dp

/** The widest a list pane gets: a large phone. */
private val LIST_MAX_WIDTH = 412.dp

/** Under this height a window is a phone on its side, where two panes would be two slivers. */
private val TWO_PANES_MIN_HEIGHT = 480.dp

/** Two panes take two phone widths beside the rail, in a window taller than a phone on its side. */
fun hasRoomForTwoPanes(width: Dp, height: Dp): Boolean = width >= PHONE_WIDTH * 2 && height >= TWO_PANES_MIN_HEIGHT

/** The list pane: as wide as a large phone, never more than half of [width]. */
fun listPaneWidth(width: Dp): Dp = min(LIST_MAX_WIDTH, width / 2)
