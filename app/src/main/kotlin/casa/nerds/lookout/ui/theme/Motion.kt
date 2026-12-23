package casa.nerds.lookout.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.unit.dp
import kotlin.math.exp

/**
 * The back gesture: the page it leaves stays under the finger, full size, over the page it goes
 * to. Sheets and the dock move as Material's sheets do.
 */
object BackMotion {
  /** How far to the side the page under starts, as a share of the width. */
  const val PARALLAX = 0.2f

  /** How far the page Back leaves goes when the swipe comes from the right edge, as a share of the finger's travel. */
  const val FROM_RIGHT = 0.3f

  /** The scrim over the page under when the gesture starts, black at this alpha: in light and in dark. It clears as the page goes. */
  const val SCRIM_LIGHT = 0.1f
  const val SCRIM_DARK = 0.4f

  /** How far the page goes before its corners are round and its shadow is there. */
  val RISE = 24.dp

  /** The corners of the moving page where the screen reports none of its own: Material's extra large shape. */
  val CORNER = 28.dp

  /** The elevation of the moving page: a thin shadow along the edge that uncovers the page under. */
  val SHADOW = 12.dp

  /** How long the right pane or the dock takes to settle once Back is let go. */
  const val SETTLE_MS = 280

  /** How long a cancelled gesture takes to put the right pane or the dock back. */
  const val CANCEL_MS = 200

  /** How long a page takes to join a finger that was already on its way when the pages came to rest. */
  const val JOIN_MS = 120

  /**
   * The length of the turn the gesture goes through between two pages: let go at a fraction of
   * the swipe, the pages settle in what remains of it.
   */
  const val SEEK_MS = TurnMotion.MS

  /** A sheet (the dock) narrows by at most this across, and lowers by at most [SHEET_Y]. */
  val SHEET_X = 48.dp
  val SHEET_Y = 24.dp

  /** How the gesture's progress moves a sheet: fast at first, then slower (Android's `BackGestureInterpolator`). */
  val Sheet: Easing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

  /** How a page or the dock settles once let go: it goes on from the finger's speed and slows down (Material's emphasized decelerate). */
  val Settle: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
}

/** A page that opens, or leaves by a button: it slides across the window, over the one that drifts [COVERED] of the width to the left and dims. */
object TurnMotion {
  const val MS = 500
  const val COVERED = 0.25f
  const val DIMMED = 0.5f

  /** A spring that does not bounce, all but at rest at the end. */
  val Slide: Easing = Easing { t -> if (t >= 1f) 1f else 1f - (1f + 10f * t) * exp(-10f * t) }
}

/** The page under the finger, [lift] (0 to 1) of the way raised over the one beneath: its corners round up to [radius] px and its shadow shows. */
internal fun GraphicsLayerScope.raisePage(lift: Float, radius: Float) {
  clip = lift > 0f
  if (!clip) return
  shape = Corners.backPreview(radius * lift)
  shadowElevation = BackMotion.SHADOW.toPx() * lift
}
