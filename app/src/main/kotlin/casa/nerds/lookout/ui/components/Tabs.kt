package casa.nerds.lookout.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlin.math.abs

/** One tab of a page: its words, and whether it takes a tap (an empty count does not). */
data class PageTabItem(val label: String, val enabled: Boolean = true)

/**
 * The row of tabs of a page (docs/ui.md "Tabs"). The tabs share the row when they fit ([TabFit]):
 * spread over it when [spread] (one pane as wide as a device), else from its start. When they do
 * not fit, the row scrolls, cuts the label of the first tab past its end, and keeps the selected
 * tab in view. A disabled tab is drawn as Material draws a disabled control and is told disabled
 * to a screen reader; selected, it stays blue.
 */
@Composable
fun PageTabRow(tabs: List<PageTabItem>, selected: Int, spread: Boolean, onSelect: (Int) -> Unit) {
  val style = MaterialTheme.typography.labelLarge
  val measurer = rememberTextMeasurer()
  val density = LocalDensity.current
  val labels = remember(tabs.map { it.label }, style, density) { tabs.map { measurer.measure(it.label, style, maxLines = 1, softWrap = false).size.width } }
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val row = constraints.maxWidth
    val fit = TabFit.fit(labels.map { it / density.density }, row / density.density, spread)
    // Whole pixels that never add up to more than the row, unless it scrolls; a spread row takes the last one up to its end.
    val widths = fit.widths.map { (it * density.density).toInt() }.toMutableList()
    if (!fit.scrolls && spread && widths.isNotEmpty()) widths[widths.lastIndex] += (row - widths.sum()).coerceAtLeast(0)
    val at = selected.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
    val indicator by animateDpAsState(with(density) { (labels.getOrNull(at) ?: 0).toDp() }, label = "tab indicator")
    PrimaryScrollableTabRow(
      selectedTabIndex = at,
      edgePadding = 0.dp,
      minTabWidth = 0.dp,
      indicator = { TabRowDefaults.PrimaryIndicator(Modifier.tabIndicatorOffset(at, matchContentSize = false), width = indicator) },
    ) {
      tabs.forEachIndexed { i, tab ->
        Tab(
          selected = i == at,
          onClick = { onSelect(i) },
          modifier = Modifier.width(with(density) { widths[i].toDp() }).height(TAB_HEIGHT),
          enabled = tab.enabled,
          unselectedContentColor = if (tab.enabled) MaterialTheme.colorScheme.onSurfaceVariant else LookoutTheme.colors.textDisabled,
        ) {
          Text(tab.label, style = style, maxLines = 1, softWrap = false)
        }
      }
    }
  }
}

/** Material's height of a tab with words only. */
private val TAB_HEIGHT = 48.dp

/** How the tabs of a page share a row, from the widths of their labels; every width is in dp. */
object TabFit {
  /** The room on each side of a label, Material's. */
  const val ROOMY = 16f

  /** The least room on each side of a label, so two labels with counts ("Pods 24", "System") never read as one. */
  const val TIGHT = 12f

  /** The most room on each side of a label in a row that scrolls, taken only to cut a label at its end. */
  const val WIDEST = 24f

  /** How much of the label cut at the end of a scrolling row shows, and how much is hidden, at least. */
  const val PEEK = 16f

  /** Whether the row [scrolls], and the width of each tab. */
  data class Fit(val scrolls: Boolean, val widths: List<Float>)

  /**
   * The tabs fit with Material's room around each label, spread over the row when [spread] or
   * from its start; else with less room, down to [TIGHT], filling the row; else the row scrolls,
   * with the room nearest Material's that cuts a label at the row's end at rest, so a reader sees
   * there is more ([PEEK]).
   */
  fun fit(labels: List<Float>, row: Float, spread: Boolean): Fit {
    val n = labels.size
    if (n == 0) return Fit(false, emptyList())
    val text = labels.sum()
    fun widths(room: Float) = labels.map { it + 2 * room }
    val fitting = (row - text) / (2 * n)
    return when {
      fitting >= ROOMY -> Fit(false, widths(if (spread) fitting else ROOMY))
      fitting >= TIGHT -> Fit(false, widths(fitting))
      else -> Fit(true, widths(ROOMS.firstOrNull { cutsAtEnd(labels, row, it) } ?: ROOMY))
    }
  }

  /** The rooms a scrolling row may take, by half dp, nearest Material's first. */
  private val ROOMS = (0..((WIDEST - TIGHT) * 2).toInt()).map { TIGHT + it / 2f }.sortedBy { abs(it - ROOMY) }

  /** Whether the end of the [row], scrolled to its start, falls inside a label with [PEEK] of it on each side. */
  private fun cutsAtEnd(labels: List<Float>, row: Float, room: Float): Boolean {
    var x = 0f
    for (label in labels) {
      val start = x + room
      val end = start + label
      if (row < end) return row - start >= PEEK && end - row >= PEEK
      x = end + room
    }
    return false
  }
}
