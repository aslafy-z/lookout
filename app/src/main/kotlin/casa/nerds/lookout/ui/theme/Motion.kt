package casa.nerds.lookout.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.PathEasing
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp

/**
 * Material 3 predictive back, with the values Android uses between activities
 * (`CrossActivityBackAnimation` of the window manager shell) and Material's sheets: what Google's
 * apps show while the back gesture lasts.
 */
object BackMotion {
  /** The leaving page shrinks to this while the finger moves, and the page under it with it. */
  const val SCALE = 0.9f

  /** How close a shrunk page comes to the edges of its box. */
  val EDGE = 8.dp

  /** How far left of its place the page under starts. */
  val BEHIND = 96.dp

  /** The corners of a shrunk page where the screen reports none of its own: Material's extra large shape. */
  val CORNER = 28.dp

  /** The scrim over the page under, black at this alpha: in light and in dark. */
  const val SCRIM_LIGHT = 0.2f
  const val SCRIM_DARK = 0.8f

  /** How long the pages take to settle once Back is let go. */
  const val SETTLE_MS = 450

  /** How long a cancelled gesture takes to put the page back. */
  const val CANCEL_MS = 150

  /**
   * The length of the transition the gesture seeks through between two pages: let go at a
   * fraction of the swipe, the pages settle in what remains of it.
   */
  const val SEEK_MS = 600

  /** A sheet (the dock) narrows by at most this across, and lowers by at most [SHEET_Y]. */
  val SHEET_X = 48.dp
  val SHEET_Y = 24.dp

  /** How the gesture's progress moves the pages: fast at first, then slower (`BackGestureInterpolator`). */
  val Gesture: Easing = CubicBezierEasing(0.1f, 0.1f, 0f, 1f)

  /** How the pages settle once let go: Material's emphasized easing. */
  val Settle: Easing by lazy {
    PathEasing(
      Path().apply {
        moveTo(0f, 0f)
        cubicTo(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f)
        cubicTo(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f)
      }
    )
  }
}
