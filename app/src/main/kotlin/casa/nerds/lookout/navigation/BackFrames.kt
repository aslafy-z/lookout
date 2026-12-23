package casa.nerds.lookout.navigation

import casa.nerds.lookout.ui.theme.BackMotion
import kotlin.math.min

/**
 * How a page is drawn while Back previews: shifted by [x] px, [lift] (0 to 1) of the way raised
 * over the page beneath, over a scrim at [scrim] (0 to 1) of the theme's, and itself at [alpha].
 */
data class BackLook(val x: Float = 0f, val lift: Float = 0f, val scrim: Float = 0f, val alpha: Float = 1f)

/**
 * The box a page fills, [width] px wide: it is raised after [rise] px of the finger's travel, and
 * the page under starts [parallax] of the width to the side.
 */
data class BackBox(val width: Float, val rise: Float, val parallax: Float)

/**
 * The back gesture between two pages: the page Back leaves goes to the right, whichever edge the
 * swipe starts on, and uncovers the page Back goes to, which comes a shorter way from the left.
 * Everything follows from how far the leaving page went, in px, whether the finger or the settling
 * sets it.
 */
object BackFrames {
  /**
   * How far the leaving page goes for a finger [travel] px from where it touched, toward the middle
   * of the screen: as far as the finger from the left edge, [BackMotion.FROM_RIGHT] of it from the
   * right one, where the page and the finger go opposite ways.
   */
  fun distance(travel: Float, fromRight: Boolean): Float = travel.coerceAtLeast(0f) * if (fromRight) BackMotion.FROM_RIGHT else 1f

  /** The page Back leaves, [distance] px from its place. */
  fun leaving(box: BackBox, distance: Float): BackLook {
    val gone = distance.coerceIn(0f, box.width)
    val lift = if (box.rise > 0f) min(1f, min(gone, box.width - gone) / box.rise) else 0f
    return BackLook(gone, lift, 1f - share(box, gone))
  }

  /** The page Back goes to, under the leaving one, at the same moment. */
  fun under(box: BackBox, distance: Float): BackLook = BackLook(-box.width * box.parallax * (1f - share(box, distance)))

  /** How far the leaving page is [t] (eased) of the way after the finger let it go as [ending] says: on to [width], or back to its place. */
  fun settled(ending: BackEnding, width: Float, t: Float): Float {
    val from = ending.distance.coerceIn(0f, width)
    return from + ((if (ending.committed) width else 0f) - from) * t
  }

  /**
   * A sheet (the dock) at [progress] (eased) of the gesture, [width] by [height] px: it narrows
   * by at most [across] px and lowers by at most [down] px toward its bottom edge. The scales
   * across and down.
   */
  fun sheet(progress: Float, width: Float, height: Float, across: Float, down: Float): Pair<Float, Float> {
    val x = if (width > 0f) 1f - min(across, width) * progress / width else 1f
    val y = if (height > 0f) 1f - min(down, height) * progress / height else 1f
    return x to y
  }

  private fun share(box: BackBox, distance: Float): Float = if (box.width > 0f) (distance / box.width).coerceIn(0f, 1f) else 0f
}
