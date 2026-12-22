package casa.nerds.lookout.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import kotlin.math.roundToInt

/**
 * A header that scrolls away as the content under it scrolls up, and comes back when the content
 * is pulled down to its top. Give [connection] to the parent with `nestedScroll`, and [header]
 * to the header's modifier.
 */
@Stable
class CollapsingHeader {
  private var height by mutableIntStateOf(0)
  private var offset by mutableFloatStateOf(0f)

  val connection =
    object : NestedScrollConnection {
      // Scrolling up first hides the header, then scrolls the content.
      override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (available.y >= 0) return Offset.Zero
        // An offset past a header that shrank since stays: a scroll up never moves it down.
        val next = (offset + available.y).coerceAtLeast(minOf(offset, -height.toFloat()))
        val used = next - offset
        offset = next
        return Offset(0f, used)
      }

      // Scrolling down shows it again once the content is back at its top.
      override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        // A header with no room to show takes none of a pull.
        if (available.y <= 0 || height == 0) return Offset.Zero
        // A header that shrank while away comes back from its own height.
        val from = maxOf(offset, -height.toFloat())
        val next = (from + available.y).coerceAtMost(0f)
        val used = next - from
        offset = next
        return Offset(0f, used)
      }
    }

  /**
   * Clipped to the space it keeps, so while it slides away it never draws over what is above it.
   * It shows at most what leaves [KEPT_UNDER_HEADER] of the height it is given under it: in a
   * short window (a phone on its side) the rest of it shows as the content scrolls it away.
   */
  fun Modifier.header(): Modifier = clipToBounds().layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
    val room = if (constraints.hasBoundedHeight) (constraints.maxHeight - KEPT_UNDER_HEADER.roundToPx()).coerceAtLeast(0) else placeable.height
    // With no room it never shows: a scroll goes to the content at once.
    height = if (room == 0) 0 else placeable.height
    val shown = (placeable.height + offset).roundToInt().coerceIn(0, minOf(placeable.height, room))
    layout(placeable.width, shown) { placeable.place(0, offset.roundToInt()) }
  }
}

/** The padding of what stands between a page's name and its tabs: none when nothing does, so the tabs follow the name. */
fun Modifier.headerPadding(): Modifier = layout { measurable, constraints ->
  val side = 16.dp.roundToPx()
  val edge = 8.dp.roundToPx()
  val placeable = measurable.measure(constraints.offset(horizontal = -2 * side, vertical = -2 * edge))
  if (placeable.height == 0) layout(constraints.minWidth, 0) {} else layout(placeable.width + 2 * side, placeable.height + 2 * edge) { placeable.place(side, edge) }
}

@Composable
fun rememberCollapsingHeader(): CollapsingHeader = remember { CollapsingHeader() }

/** What a header leaves under it in a short window: the tab row and a row of content. */
private val KEPT_UNDER_HEADER = 120.dp
