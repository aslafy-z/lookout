package casa.nerds.lookout.navigation

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

/**
 * Where a page stands while Back previews the page under it: its [scale] about its centre, its
 * shift by [x] and [y] px, and its [alpha].
 */
data class BackFrame(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f, val alpha: Float = 1f) {
  /** The frame [t] of the way from this one to [to]. */
  fun towards(to: BackFrame, t: Float): BackFrame = BackFrame(mix(scale, to.scale, t), mix(x, to.x, t), mix(y, to.y, t), mix(alpha, to.alpha, t))
}

/**
 * The box a page fills, [width] by [height] px: a shrunk page keeps [edge] px from its sides,
 * [behind] px is how far left of its place the page under it starts, and [scale] is how small the
 * leaving page gets.
 */
data class BackBox(val width: Float, val height: Float, val edge: Float, val behind: Float, val scale: Float)

/**
 * Material 3 predictive back between two pages, as Android draws it between activities: while the
 * finger moves the leaving page shrinks toward the side the swipe heads to, follows the finger up
 * or down a little, and the page under it shrinks with it from a little to its left. Let go, the
 * leaving page slides on and fades, the page under takes its place.
 */
object BackFrames {
  /** The page Back leaves at [progress] (eased, 0 to 1) of a swipe from [fromRight] or the left, the finger [dy] px below where it started. */
  fun leaving(box: BackBox, progress: Float, fromRight: Boolean, dy: Float): BackFrame {
    val scale = mix(1f, box.scale, progress)
    // From the left edge the page heads right until its edge is [edge] from the box's; from the right it shrinks in place.
    val x = if (fromRight) 0f else progress * max(0f, box.width * (1f - box.scale) / 2f - box.edge)
    return BackFrame(scale, x, shift(box, scale, dy))
  }

  /** The page Back goes to, under the leaving one, at the same moment. */
  fun under(box: BackBox, progress: Float, dy: Float): BackFrame {
    val scale = mix(1f, box.scale, progress)
    return BackFrame(scale, -box.behind, shift(box, scale, dy))
  }

  /** The page under at rest before the gesture: full size, [BackBox.behind] to the left. */
  fun underAtRest(box: BackBox): BackFrame = BackFrame(x = -box.behind)

  /**
   * The leaving page after Back was let go at [from], [t] (eased) of the way to its end and
   * [linear] of the time: full size again, past where it was by [BackBox.behind], gone in the
   * first fifth of the time.
   */
  fun leavingSettled(box: BackBox, from: BackFrame, t: Float, linear: Float): BackFrame {
    val left = box.width * (1f - from.scale) / 2f + from.x
    return BackFrame(mix(from.scale, 1f, t), mix(from.x, left + box.behind, t), mix(from.y, 0f, t), max(0f, 1f - linear * 5f))
  }

  /** The page under after Back was let go at [from], [t] (eased) of the way to its place. */
  fun underSettled(from: BackFrame, t: Float): BackFrame = from.towards(BackFrame(), t)

  /** The corners of a page at [progress] of the gesture: they round in the first fifth of it, up to [radius] px. */
  fun corner(progress: Float, radius: Float): Float = radius * min(1f, progress * 5f)

  /** The scrim over the page under: [most] while the finger moves, gone as the pages settle ([linear] of the time). */
  fun scrim(most: Float, linear: Float): Float = most * (1f - linear)

  /**
   * How far a page of [scale] follows a finger [dy] px below where it started: the finger's
   * move up to half the box's height, decelerated, never past [BackBox.edge] from the box's edge.
   */
  fun shift(box: BackBox, scale: Float, dy: Float): Float {
    if (dy == 0f || box.height <= 0f) return 0f
    val half = box.height / 2f
    val ratio = min(half, abs(dy)) / half
    val decelerated = 1f - (1f - ratio) * (1f - ratio)
    return max(0f, (box.height - box.height * scale) / 2f - box.edge) * decelerated * sign(dy)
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
}

private fun mix(from: Float, to: Float, t: Float): Float = from + (to - from) * t
