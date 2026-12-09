package casa.nerds.lookout.navigation

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.kube.VeleroFiles

/**
 * The fold of a foldable, in the window: where it starts, [at] from the left (or the top), the
 * [gap] a hinge hides past it (none on a fold of one screen), and whether its two sides stand at
 * an angle.
 */
data class Fold(val vertical: Boolean, val at: Dp, val halfOpened: Boolean, val gap: Dp = 0.dp)

/** Where the tabs are. */
enum class NavPlace {
  /** A phone, either way up: whatever Material picks for it. */
  PHONE,

  /** A bar under the panes: the window is too narrow for a rail and two panes. */
  BAR,

  /** A rail at the start, with the cluster at its top and Settings at its foot. */
  RAIL,
}

/** Where a screen that wants the width (a log, a shell) goes. */
enum class WidePlace {
  /** One pane: it takes the window, as on a phone. */
  ALONE,

  /** A wide and short window: it takes the right pane, and the list narrows to its compact width. */
  BESIDE,

  /** A tall window: a log docks under both panes, which stay. */
  DOCK,
}

/** A width the list pane rests at. */
enum class ListAnchor {
  /** Out of sight: the detail has the whole width. */
  FOLDED,

  /** Glyph, name and one count a row. */
  COMPACT,

  /** The list as on a phone; on a foldable, up to the fold. */
  FULL,

  /** Half the room. */
  HALF,
}

/**
 * How a window lays out: where the tabs are, whether two panes fit beside them, where a log goes,
 * and the widths the list rests at ([anchors], empty with one pane). [foldAt] is the vertical fold
 * the panes split on, from the start of the panes, and [foldGap] what a hinge hides past it;
 * [dockFold] the horizontal fold the dock's top sits on, from the top of the window, and
 * [dockFoldGap] what a hinge hides under it. While [pending] a window of two panes does not know yet
 * where its fold is: its panes are not composed, so none starts at a width it then leaves.
 */
data class LargeScreen(val nav: NavPlace, val twoPanes: Boolean, val wide: WidePlace, val anchors: Map<ListAnchor, Dp> = emptyMap(), val foldAt: Dp? = null, val foldHalfOpened: Boolean = false, val dockFold: Dp? = null, val foldGap: Dp = 0.dp, val dockFoldGap: Dp = 0.dp, val pending: Boolean = false) {
  companion object {
    /** The layout of a window of [width] by [height], with [fold] when it lies on one; [rtl]: the rail and the list are on the right. */
    fun of(width: Dp, height: Dp, fold: Fold? = null, rtl: Boolean = false): LargeScreen {
      if (width < MEDIUM_WIDTH || height < TWO_PANES_MIN_HEIGHT) return LargeScreen(NavPlace.PHONE, twoPanes = false, WidePlace.ALONE)
      val nav = if (width >= RAIL_MIN_WIDTH) NavPlace.RAIL else NavPlace.BAR
      val rail = if (nav == NavPlace.RAIL) RAIL_WIDTH else 0.dp
      val room = width - rail
      if (room < PHONE_WIDTH * 2) return LargeScreen(nav, twoPanes = false, WidePlace.ALONE)
      // A vertical fold with a phone's width on each side is where the panes part, measured from the start of the panes.
      val vertical = fold?.takeIf { it.vertical }
      val foldAt = vertical?.let { if (rtl) width - rail - it.at - it.gap else it.at - rail }?.takeIf { it >= PHONE_WIDTH && room - it - vertical.gap >= PHONE_WIDTH }
      val full = foldAt ?: min(LIST_WIDTH, room / 2)
      // In a book the panes are its two halves: any other width would lay a page across the hinge.
      val book = fold?.halfOpened == true && foldAt != null
      val anchors =
        if (book) mapOf(ListAnchor.FULL to full)
        else
          buildMap {
            put(ListAnchor.FOLDED, 0.dp)
            put(ListAnchor.COMPACT, COMPACT_WIDTH)
            put(ListAnchor.FULL, full)
            if (foldAt == null && room / 2 - full >= ANCHOR_GAP) put(ListAnchor.HALF, room / 2)
          }
      // The room over a bar: the panes over a dock need it, the rail takes none of the height.
      val panes = height - (if (nav == NavPlace.BAR) BAR_HEIGHT else 0.dp)
      val tall = panes >= DOCK_MIN_HEIGHT
      // A horizontal fold carries the dock when the dock past it, and past what a hinge hides, keeps its least height above the bar.
      val horizontal = fold?.takeIf { tall && !it.vertical && it.at >= TWO_PANES_MIN_HEIGHT && panes - it.at - it.gap >= DOCK_MIN }
      return LargeScreen(nav, twoPanes = true, if (tall) WidePlace.DOCK else WidePlace.BESIDE, anchors, foldAt, book, horizontal?.at, if (foldAt != null) vertical.gap else 0.dp, horizontal?.gap ?: 0.dp)
    }

    /** Under this width a window is a phone. */
    val MEDIUM_WIDTH = 600.dp

    /** The rail and two panes of 400 dp; also the least window whose half holds the rail and a phone's width. */
    val RAIL_MIN_WIDTH = 880.dp
    val RAIL_WIDTH = 80.dp

    /** The list at rest. */
    val LIST_WIDTH = 400.dp

    /** The list beside a log: a glyph, a name cut in its middle, one count. */
    val COMPACT_WIDTH = 152.dp

    /** Under this width a list draws its compact rows. */
    val COMPACT_BELOW = 280.dp

    /** Two anchors closer than this are one. */
    private val ANCHOR_GAP = 48.dp

    /**
     * From this height under the tabs a window holds two panes over a dock: the panes keep the
     * room of an object page (560 dp) and the dock its header and a dozen lines, with the system bars.
     */
    val DOCK_MIN_HEIGHT = 1000.dp

    /** The height a bar of tabs takes. */
    val BAR_HEIGHT = 80.dp

    /** The least height of an open dock, and of its strip. */
    val DOCK_MIN = 200.dp
    val DOCK_STRIP = 48.dp
  }
}

/** Where the vertical fold the panes part on starts and ends across the window, from its start edge; null without one. */
val LargeScreen.foldSpan: Pair<Dp, Dp>?
  get() = foldAt?.let { at -> (if (nav == NavPlace.RAIL) LargeScreen.RAIL_WIDTH else 0.dp).let { rail -> rail + at to rail + at + foldGap } }

/**
 * The anchor the list goes to by itself: compact beside what wants the width, full otherwise. A
 * log that docks is never beside the list, so in a tall window this is a shell. In a book there
 * is no compact width: what wants the width takes the half past the hinge.
 */
fun LargeScreen.restingAnchor(wantsWidth: Boolean): ListAnchor = if (wantsWidth && ListAnchor.COMPACT in anchors) ListAnchor.COMPACT else ListAnchor.FULL

/** The anchor a drag let go at [width], moving at [velocity] (per second), settles on. */
fun LargeScreen.anchorNear(width: Dp, velocity: Dp): ListAnchor {
  val aim = width + velocity * FLING_SECONDS
  return anchors.minBy { (_, at) -> (at - aim).value.let { if (it < 0) -it else it } }.key
}

/** The next anchor from [from], wider or narrower; [from] itself at the end. */
fun LargeScreen.anchorBeside(from: ListAnchor, wider: Boolean): ListAnchor {
  val order = anchors.entries.sortedBy { it.value }.map { it.key }
  return order.getOrElse(order.indexOf(from) + if (wider) 1 else -1) { from }
}

/** How far ahead a fling aims. */
private const val FLING_SECONDS = 0.15f

/**
 * From a horizontal fold [fold] down from the top of a pane area [area] high to its foot, the
 * height a dock on the fold takes; null when that leaves the dock under its least height past a
 * hinge hiding [gap] (the navigation bar under a bar of tabs takes from the area what the window
 * did not count): the dock then opens at its share of the height instead, never with its header
 * under the hinge.
 */
fun dockToFold(area: Dp, fold: Dp?, gap: Dp): Dp? = fold?.let { area - it }?.takeIf { it - gap >= LargeScreen.DOCK_MIN }

/**
 * The height of the open dock in a pane area [height] high: [fraction] of it, on the fold when
 * the window has a horizontal one ([toFold], from the fold to the bottom of the area), never
 * under [LargeScreen.DOCK_MIN] and never past what leaves the panes a phone on its side.
 */
fun dockHeight(height: Dp, fraction: Float, toFold: Dp? = null): Dp = (toFold ?: (height * fraction)).coerceIn(LargeScreen.DOCK_MIN, dockMost(height))

/** The most an open dock takes of a pane area [height] high: what leaves the panes a phone on its side. */
private fun dockMost(height: Dp): Dp = (height - TWO_PANES_MIN_HEIGHT).coerceAtLeast(LargeScreen.DOCK_MIN)

/**
 * The height a drag of [by] (down is positive) takes a dock [from] high to, in a pane area
 * [height] high: never past its most, so a drag back moves it at once, and never under its strip.
 */
fun dockDragged(from: Dp, by: Dp, height: Dp): Dp = (from - by).coerceIn(LargeScreen.DOCK_STRIP, dockMost(height))

/**
 * The share of a pane area [height] high a dock opens at: [DOCK_FRACTION], less where that would
 * leave the panes under [PANES_OVER_DOCK], the room an object page needs for its header, its
 * tabs, a card and its action bar.
 */
fun dockFraction(height: Dp): Float = minOf(DOCK_FRACTION, ((height - PANES_OVER_DOCK) / height).coerceAtLeast(0f))

/** What the panes keep over a dock as it opens, when the window has it. */
private val PANES_OVER_DOCK = 560.dp

/** The share of the height a dock opens at. */
const val DOCK_FRACTION = 0.4f

/**
 * Where the dock's handle starts, from the start of the dock. Across a flat fold it keeps to the
 * right half, clear of the crease; a dock drawn under the right pane only ([pastFold], a book
 * posture) is clear of it already.
 */
fun LargeScreen.dockHandleStart(pastFold: Boolean): Dp = foldAt?.takeIf { !pastFold }?.let { it + FOLD_CLEARANCE } ?: 0.dp

/** How far past a fold a control that is grabbed stands. */
private val FOLD_CLEARANCE = 72.dp

/** Whether the screen of [key] wants the width: the list beside it narrows by itself. */
fun wantsWidth(key: NavKey): Boolean = paneOf(key) == Pane.FULL

/** Whether the screen of [key] docks under the panes of a tall window: a log, which is read, not typed in. */
fun docks(key: NavKey): Boolean =
  when (key) {
    is LogsKey,
    is TalosLogKey -> true
    is VeleroFileKey -> key.file.target in VeleroFiles.LOGS
    else -> false
  }
