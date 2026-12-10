package casa.nerds.lookout.ui.logs

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * How far the lines of a log that does not wrap are scrolled sideways, all of them together, as
 * in a terminal. The reach is the most any line measured so far runs past its column: the lines
 * are learnt as they are laid out, so a log of thousands of lines is never measured whole.
 */
class LineReach {
  /** How far the messages are moved to the left, in px, from 0 to [reach]. Read where a row is placed, so a scroll places the rows again and composes none. */
  var offset by mutableFloatStateOf(0f)
    private set

  /** The most a line laid out since the last [reset] runs past its column, in px. */
  var reach = 0f
    private set

  /** Changes at each [reset]: a row reads it as it is measured, so every row shown is measured again and tells its width anew. */
  var generation by mutableIntStateOf(0)
    private set

  /** A row's message ran [overflow] px past its column (negative when it fits). */
  fun seen(overflow: Float) {
    if (overflow > reach) reach = overflow
  }

  /** Moves the lines by a drag's [delta] (negative when the finger goes left), within the reach, and gives what was taken of it. */
  fun scrollBy(delta: Float): Float {
    val next = (offset - delta).coerceIn(0f, reach)
    val taken = offset - next
    offset = next
    return taken
  }

  /** Back to the start of the lines, the reach learnt again from the rows measured next: other lines, another width, or the other way to lay them out. */
  fun reset() {
    offset = 0f
    reach = 0f
    generation++
  }
}

/** Where the row of a line starts its time, and the room after the time and after the tag. */
internal val ROW_START = 16.dp
internal val COLUMN_GAP = 12.dp

/** The room a row of [pane] width leaves its message after the [time] and [tag] columns it has, when the message runs to the edge. */
internal fun messageWidth(pane: Dp, time: Dp?, tag: Dp?): Dp {
  var left = pane - ROW_START
  if (time != null) left -= time + COLUMN_GAP
  if (tag != null) left -= tag + COLUMN_GAP
  return left.coerceAtLeast(0.dp)
}

/**
 * Whether [line] is about wider than [widthPx], drawn [charPx] a character, its level taking its
 * five letters and a space's room before the message, unless [levelApart] (a column of its own,
 * already out of [widthPx]). Wide characters and tabs make it a guess, enough to tell which lines
 * a tap shows whole; a line with fields opens on a tap anyway.
 */
internal fun runsPast(line: LogLine, charPx: Float, widthPx: Float, levelApart: Boolean = false): Boolean {
  val level = if (levelApart) 0 else line.level?.let { it.take(LEVEL_CHARS).length + 1 } ?: 0
  return (level + line.text.length) * charPx > widthPx
}

/**
 * Whether the time and tag of an unwrapped line stay in place while its message scrolls: only
 * while the message keeps [PINNED_MIN_CHARS] characters of [messagePx] at [charPx] a character.
 * Past that (a phone at a large font, a time with its day) they scroll with the message, as in a
 * terminal, or a scroll would show a few characters at a time.
 */
internal fun pinsColumns(messagePx: Float, charPx: Float): Boolean = charPx > 0f && messagePx >= PINNED_MIN_CHARS * charPx

/** The fewest characters of a message that keep the time and tag of an unwrapped line in place. */
internal const val PINNED_MIN_CHARS = 24

/** How many letters of a level a line shows. */
internal const val LEVEL_CHARS = 5

/**
 * Lays the content out on one row of its full width and shows the part [reach] scrolled to,
 * keeping the width it is given; [end] is the room left after the end of the longest line. Clip
 * the content before this: what is moved out of the column is drawn outside it otherwise.
 */
internal fun Modifier.slides(reach: LineReach, end: Dp): Modifier = layout { measurable, constraints ->
  // Read so that a reset measures the row again and it tells its width anew.
  reach.generation
  val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
  val width = if (constraints.hasBoundedWidth) constraints.maxWidth else placeable.width
  reach.seen((placeable.width + end.roundToPx() - width).toFloat())
  layout(width, placeable.height) { placeable.place(-reach.offset.roundToInt(), 0) }
}
