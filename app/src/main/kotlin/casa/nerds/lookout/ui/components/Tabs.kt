package casa.nerds.lookout.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlin.math.roundToInt

/** One tab of a page: its words, and whether it takes a tap (an empty count does not). */
data class PageTabItem(val label: String, val enabled: Boolean = true)

/**
 * The row of tabs of a page (docs/ui.md "Tabs"): the tabs fit it when they can ([TabFit.fit]),
 * else it scrolls, with a word cut at each edge that has tabs past it and the selected tab in
 * view ([TabFit.offset]). A disabled tab is drawn as Material draws a disabled control and is
 * told disabled to a screen reader; selected, it stays blue.
 */
@Composable
fun PageTabRow(tabs: List<PageTabItem>, selected: Int, onSelect: (Int) -> Unit) {
  if (tabs.isEmpty()) return
  val style = MaterialTheme.typography.labelLarge
  val measurer = rememberTextMeasurer()
  val density = LocalDensity.current
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val labels =
    remember(tabs, style, density, rtl) {
      tabs.map { tab ->
        val layout = measurer.measure(tab.label, style, maxLines = 1, softWrap = false)
        val width = layout.size.width / density.density
        // Each word's extent from the label's start, the side the row starts from.
        val words =
          WORD.findAll(tab.label).map { m ->
            val a = layout.getHorizontalPosition(m.range.first, true) / density.density
            val b = layout.getHorizontalPosition(m.range.last + 1, true) / density.density
            if (rtl) (width - maxOf(a, b))..(width - minOf(a, b)) else minOf(a, b)..maxOf(a, b)
          }.toList()
        TabFit.Label(width, words, tab.enabled)
      }
    }
  val at = selected.coerceIn(0, tabs.lastIndex)
  BoxWithConstraints(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
    val row = constraints.maxWidth
    val fit = remember(labels, row) { TabFit.fit(labels, row / density.density) }
    // Whole pixels that never add up to more than the row, unless it scrolls; the room after a label takes what rounding leaves.
    val widths = remember(fit, density) { fit.widths.map { (it * density.density).toInt() } }
    val befores = remember(fit, density) { fit.rooms.map { (it.first * density.density).toInt() } }
    val scroll = rememberScrollState()
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(at, fit, row) {
      val to = (TabFit.offset(labels, fit, row / density.density, at) * density.density).roundToInt()
      if (placed) scroll.animateScrollTo(to, tween(MOTION, easing = FastOutSlowInEasing)) else scroll.scrollTo(to)
      placed = true
    }
    val start = widths.take(at).sum() + befores[at]
    val indicatorStart by animateDpAsState(with(density) { start.toDp() }, tween(MOTION, easing = FastOutSlowInEasing), label = "tab indicator start")
    val indicatorWidth by animateDpAsState(labels[at].width.dp, tween(MOTION, easing = FastOutSlowInEasing), label = "tab indicator width")
    Column {
      Box(Modifier.horizontalScroll(scroll)) {
        Row(Modifier.selectableGroup()) {
          tabs.forEachIndexed { i, tab ->
            Tab(
              selected = i == at,
              onClick = { onSelect(i) },
              modifier = Modifier.width(with(density) { widths[i].toDp() }).heightIn(min = TAB_HEIGHT),
              enabled = tab.enabled,
              selectedContentColor = MaterialTheme.colorScheme.primary,
              unselectedContentColor = if (tab.enabled) MaterialTheme.colorScheme.onSurfaceVariant else LookoutTheme.colors.textDisabled,
            ) {
              Text(tab.label, Modifier.fillMaxWidth().padding(start = with(density) { befores[i].toDp() }), style = style, maxLines = 1, softWrap = false)
            }
          }
        }
        TabRowDefaults.PrimaryIndicator(Modifier.align(Alignment.BottomStart).offset(x = indicatorStart), width = indicatorWidth)
      }
      HorizontalDivider()
    }
  }
}

/** Material's height of a tab with words only. */
private val TAB_HEIGHT = 48.dp

/** Material's motion of a tab row, in ms: the indicator and the scroll move together. */
private const val MOTION = 250

private val WORD = Regex("""\S+""")
