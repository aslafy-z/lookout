package casa.nerds.lookout.navigation

import casa.nerds.lookout.data.ShellPlace
import androidx.compose.ui.unit.dp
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
    is IntegrationScreen -> key.pane
    Tabs,
    is SearchKey,
    SettingsKey,
    is TalosTypesKey,
    is TalosResourcesKey,
    TalosFleetTypesKey,
    is TalosFleetKey,
    is KindKey,
    is TalosFilesKey -> Pane.LIST
    is LogsKey,
    is ShellKey,
    is TalosLogKey -> Pane.FULL
    is ObjectKey -> integrationScreen(key)?.pane ?: Pane.DETAIL
    else -> Pane.DETAIL
  }

/**
 * Two panes: the index in the back stack of the list on the left, of the screen on the right
 * (null: nothing open yet), and of the log docked under both (null: none).
 */
data class TwoPanes(val list: Int, val detail: Int?, val dock: Int? = null)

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
 * How [stack] shows in a window with two panes. What wants the width ([Pane.FULL]) takes the right
 * pane; in a tall window ([WidePlace.DOCK]) a log at the top ([docks]) goes under the panes, which
 * show the rest of the stack. Null when the top shows alone.
 */
fun <T> largePanes(stack: List<T>, pane: (T) -> Pane, docks: (T) -> Boolean, wide: WidePlace): TwoPanes? {
  val beside: (T) -> Pane = { if (pane(it) == Pane.FULL) Pane.DETAIL else pane(it) }
  if (wide == WidePlace.DOCK && stack.size > 1 && docks(stack.last())) return twoPanes(stack.dropLast(1), beside)?.copy(dock = stack.lastIndex)
  return twoPanes(stack, beside)
}

/** What Back changes in two panes when the list on the left stays: the right pane or the dock. */
sealed interface PanePop {
  /** The log docked at the top closes; the panes keep what they show. */
  data object Dock : PanePop

  /** The right pane shows the screen at [under] in the back stack, or the list's page at rest when null. */
  data class Detail(val under: Int?) : PanePop
}

/**
 * What Back does to [stack] shown in two panes ([largePanes]), when it leaves the list where it
 * is and changes only the right pane or closes the dock; null when the list changes too, or the
 * panes give way to one screen.
 */
fun <T> panePop(stack: List<T>, pane: (T) -> Pane, docks: (T) -> Boolean, wide: WidePlace): PanePop? {
  if (stack.size < 2) return null
  val now = largePanes(stack, pane, docks, wide) ?: return null
  val before = largePanes(stack.dropLast(1), pane, docks, wide) ?: return null
  if (before.list != now.list || before.dock != null) return null
  return when (stack.lastIndex) {
    now.dock -> PanePop.Dock
    now.detail -> PanePop.Detail(before.detail)
    else -> null
  }
}

/**
 * A change of the stack under the log docked at its top, when [docked]: the log steps aside,
 * [change] runs, and the log returns to the top unless [change] opened another one.
 */
fun MutableList<NavKey>.underDock(docked: Boolean, change: MutableList<NavKey>.() -> Unit) {
  val log = if (docked && size > 1 && docks(last())) removeAt(lastIndex) else null
  change()
  if (log != null && !docks(last())) add(log)
}

/** [target] opens over the top, once: a page already there stays. */
fun MutableList<NavKey>.openOnTop(target: NavKey) {
  if (lastOrNull() != target.opened) push(target)
}

/**
 * [owner] opens [target]. What stood above [owner] gives way: from the list on the left, the
 * right pane shows [target] alone; from the top of the stack, it is a push.
 */
fun MutableList<NavKey>.openFrom(owner: NavKey, target: NavKey) {
  val at = lastIndexOf(owner)
  if (at >= 0) while (lastIndex > at) removeAt(lastIndex)
  push(target)
}

/**
 * [owner], a page drawn in the panes, opens [target], with a log docked at the top when [docked].
 * From a page on the stack, what stood above it gives way ([openFrom]). From the page a list shows
 * at rest ([atRest], drawn while only the root is open), that page is opened for good and
 * [target] over it, so a list there moves to the left. From the docked log, or a page already
 * gone, [target] opens over what the panes show.
 */
fun MutableList<NavKey>.openInPanes(owner: NavKey, target: NavKey, docked: Boolean, atRest: Boolean) =
  underDock(docked) {
    when {
      owner in this -> openFrom(owner, target)
      atRest && size == 1 && !docks(owner) -> {
        add(owner)
        push(target)
      }
      else -> openOnTop(target)
    }
  }

/** Whether the pages open are left by their cluster: [now] is in use where [last] was, and not through a link ([linked]), which opened pages of its own. */
fun leavesPages(last: String?, now: String?, linked: String?): Boolean = last != null && now != last && (now == null || now != linked)

/** The pages that read the cluster in use close, after a switch to another: the tabs, Settings, the clusters' pages and the licenses stay. */
fun MutableList<NavKey>.closeClusterPages() {
  val root = firstOrNull() ?: return
  removeAll { it != root && it != SettingsKey && it != LicensesKey && it !is ClusterKey }
}

/** [owner] closes, with what it opened; from the top of the stack, it is a pop. The root stays. */
fun MutableList<NavKey>.closeFrom(owner: NavKey) {
  val at = lastIndexOf(owner).takeIf { it >= 0 } ?: lastIndex
  while (size > maxOf(at, 1)) removeAt(lastIndex)
}

/** The shell open in this stack that [change] would close, if any: in two panes the person is asked first. */
fun List<NavKey>.shellClosedBy(change: MutableList<NavKey>.() -> Unit): ShellKey? {
  val shells = filterIsInstance<ShellKey>()
  if (shells.isEmpty()) return null
  val after = toMutableList().apply(change)
  return shells.firstOrNull { it !in after }
}

/** The shell open in this stack that a link, or another cluster, closes only once the person agrees ([asksBeforeClosing]). */
fun List<NavKey>.shellToLeave(open: ShellPlace?, cluster: String?): ShellKey? = filterIsInstance<ShellKey>().firstOrNull { it.asksBeforeClosing(open, cluster) }

/**
 * Whether closing this shell asks first. A node shell always does: its pod outlives it. A Talos
 * debug shell too, which no shell window covers. Any other only while its session can still run:
 * the shell window [open] covers its pod in [cluster], in the container it opened with or a debug
 * container added beside it.
 */
fun ShellKey.asksBeforeClosing(open: ShellPlace?, cluster: String?): Boolean =
  node != null || talos != null || (open != null && open.cluster == cluster && open.target.namespace == namespace && open.target.pod == pod)


/** What the page of [key] is about, when it is a log or a shell: the row of a list that opens that object or machine is the one marked. */
fun subjectOf(key: NavKey): NavKey? =
  when (key) {
    is LogsKey -> ObjectKey(key.kind, key.namespace, key.name)
    is ShellKey -> ObjectKey("Pod", key.namespace, key.pod)
    is TalosLogKey -> MachineKey(key.node, key.machine)
    else -> null
  }

/** The narrowest width a phone screen is laid out for. */
internal val PHONE_WIDTH = 360.dp

/** Under this height a window is a phone on its side, where two panes would be two slivers. */
internal val TWO_PANES_MIN_HEIGHT = 480.dp
