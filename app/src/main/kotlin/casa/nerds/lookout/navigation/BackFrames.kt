package casa.nerds.lookout.navigation

import kotlin.math.min

/**
 * How a page is drawn while Back previews: shifted by [x] px, [lift] (0 to 1) of the way raised
 * over the page beneath, over a scrim at [scrim] (0 to 1) of the theme's.
 */
data class BackLook(val x: Float = 0f, val lift: Float = 0f, val scrim: Float = 0f)

/**
 * The box a page fills, [width] px wide: it is raised after [rise] px of the finger's travel, and
 * the page under starts [parallax] of the width to the side.
 */
data class BackBox(val width: Float, val rise: Float, val parallax: Float)

/**
 * The back gesture between two pages: the page Back leaves is under the finger, as far as the
 * finger went, and uncovers the page Back goes to, which comes a shorter way from the side the
 * swipe started on. Everything follows from that one distance, in px, whether the finger or the
 * settling sets it; a swipe from the right edge is the mirror of one from the left.
 */
object BackFrames {
  /** The page Back leaves, [distance] px from its place. */
  fun leaving(box: BackBox, distance: Float, fromRight: Boolean): BackLook {
    val gone = distance.coerceIn(0f, box.width)
    val lift = if (box.rise > 0f) min(1f, min(gone, box.width - gone) / box.rise) else 0f
    return BackLook(if (fromRight) -gone else gone, lift, 1f - share(box, gone))
  }

  /** The page Back goes to, under the leaving one, at the same moment. */
  fun under(box: BackBox, distance: Float, fromRight: Boolean): BackLook {
    val side = box.width * box.parallax * (1f - share(box, distance))
    return BackLook(if (fromRight) side else -side)
  }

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
