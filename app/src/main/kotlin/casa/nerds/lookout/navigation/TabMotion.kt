package casa.nerds.lookout.navigation

import kotlin.math.PI
import kotlin.math.sin

/** Where a named part of a tab's icon stands at one moment of its motion; the defaults are its drawing at rest. */
data class Pose(val trimEnd: Float = 1f, val translateY: Float = 0f)

/**
 * The motion each tab's icon plays once when its tab opens, by its parts named in `res/drawable`,
 * at a time `t` from 0 to 1 over [MS]. Each says what the tab holds, and ends on the drawing at rest:
 * Now's trace draws itself, the two machines rise in turn, the events' lines fill in from the top,
 * the four squares of Browse rise one after the other.
 */
object TabMotion {
  const val MS = 560

  /** How high a machine rises, in the icon's 24 units: less is lost at 24 dp. */
  private const val RISE = 3.5f

  /** How high a square of Browse rises, in the icon's 24 units. */
  private const val SQUARE_RISE = 2.5f

  /** How much of Now's trace shows as it starts, so the icon never blinks out. */
  private const val TRACE_START = 0.15f

  /** The parts of each icon that move. */
  fun parts(tab: TopLevel): List<String> =
    when (tab) {
      TopLevel.NOW -> listOf("trace")
      TopLevel.ORBIT -> listOf("top", "bottom")
      TopLevel.EVENTS -> listOf("line0", "line1", "line2")
      TopLevel.SEARCH -> listOf("square0", "square1", "square2", "square3")
    }

  fun pose(tab: TopLevel, part: String, t: Float): Pose =
    when (tab) {
      TopLevel.NOW -> Pose(trimEnd = TRACE_START + (1 - TRACE_START) * easeOut(phase(t, 0f, 0.8f)))
      TopLevel.ORBIT -> Pose(translateY = -RISE * bump(if (part == "top") phase(t, 0f, 0.55f) else phase(t, 0.3f, 0.85f)))
      TopLevel.EVENTS -> {
        val i = part.removePrefix("line").toIntOrNull() ?: 0
        Pose(trimEnd = easeOut(phase(t, i * 0.15f, 0.5f + i * 0.15f)))
      }
      TopLevel.SEARCH -> {
        val i = part.removePrefix("square").toIntOrNull() ?: 0
        Pose(translateY = -SQUARE_RISE * bump(phase(t, i * 0.15f, 0.45f + i * 0.15f)))
      }
    }

  /** Where [t] stands between [from] and [to], held at 0 before and 1 after. */
  private fun phase(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

  private fun easeOut(p: Float): Float = 1 - (1 - p) * (1 - p) * (1 - p)

  /** Up and back down, smoothly: 0 at both ends, 1 in the middle. */
  private fun bump(p: Float): Float = sin(PI.toFloat() * p)
}
