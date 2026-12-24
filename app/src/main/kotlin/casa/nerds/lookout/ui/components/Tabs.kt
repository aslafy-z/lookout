package casa.nerds.lookout.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * One tab of a page: its words, and whether it takes a tap (an empty count does not). [alert] is
 * the glyph before the words, selected or not, for what the tab holds that a person has to see (a
 * webhook down); a screen reader hears [said] then in place of the words.
 */
data class PageTabItem(val label: String, val enabled: Boolean = true, val alert: Health? = null, val said: String? = null)

/** The room the glyph of [tab] takes before its words, at [fontScale], in dp. */
private fun alertRoom(tab: PageTabItem, fontScale: Float): Float = if (tab.alert == null) 0f else ALERT_GLYPH.value * fontScale + ALERT_GAP.value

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
        val room = alertRoom(tab, density.fontScale)
        val width = layout.size.width / density.density
        // Each word's extent from the label's start, the side the row starts from.
        val words =
          WORD.findAll(tab.label).map { m ->
            val a = layout.getHorizontalPosition(m.range.first, true) / density.density
            val b = layout.getHorizontalPosition(m.range.last + 1, true) / density.density
            if (rtl) (room + width - maxOf(a, b))..(room + width - minOf(a, b)) else room + minOf(a, b)..room + maxOf(a, b)
          }.toList()
        TabFit.Label(room + width, words, tab.enabled)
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
              Row(Modifier.fillMaxWidth().padding(start = with(density) { befores[i].toDp() }), verticalAlignment = Alignment.CenterVertically) {
                tab.alert?.let { HealthGlyph(it, Modifier.padding(end = ALERT_GAP), ALERT_GLYPH, describe = false) }
                Text(tab.label, tab.said?.let { said -> Modifier.semantics { contentDescription = said } } ?: Modifier, style = style, maxLines = 1, softWrap = false)
              }
            }
          }
        }
        TabRowDefaults.PrimaryIndicator(Modifier.align(Alignment.BottomStart).offset(x = indicatorStart), width = indicatorWidth)
      }
      HorizontalDivider()
    }
  }
}

/**
 * The pages a pager holds under a row of tabs ([keys], what each tab is, in the row's order): the
 * tabs that take a tap ([enabled]) and [held], the tab shown, even once it stops taking one. A
 * swipe so passes over a disabled tab, which keeps its place in the row.
 */
class TabPages<K>(val keys: List<K>, enabled: List<Boolean>, held: K?) {
  val pages: List<K> = keys.filterIndexed { i, k -> enabled.getOrElse(i) { true } || k == held }
  val size: Int
    get() = pages.size

  /** The place in the row of the tab on [page]; the first when there is no such page. */
  fun tabOf(page: Int): Int = pages.getOrNull(page)?.let(keys::indexOf)?.coerceAtLeast(0) ?: 0

  /** The page of the tab at [tab] in the row, or -1 when the pager does not hold it. */
  fun pageOf(tab: Int): Int = keys.getOrNull(tab)?.let(pages::indexOf) ?: -1

  /** The page a pager opens on for the [tab] kept: its own, else the first (the Overview). */
  fun initial(tab: K): Int = pages.indexOf(tab).coerceAtLeast(0)
}

/**
 * A row of tabs over the pages they open (docs/ui.md "Tabs"): [keys] say what each tab is,
 * [items] how it reads, [page] draws one. The pager holds only the tabs that take a tap and the
 * one shown ([TabPages]), and keeps the page shown by its key when a tab comes back ("Events 0"
 * once events arrive). The row shows when there is more than one tab. [tab] is the screen's to
 * keep, told by [onTab]: back on the page it may come later (Metrics, System), and until it is
 * there, or the person picks another, the page position does not replace it. A tab kept that no
 * longer takes a tap opens the first. A [tab] the screen sets itself scrolls the pager to it, at
 * rest only ([TabFollow]).
 */
@Composable
fun <K : Any> ColumnScope.TabPager(keys: List<K>, items: List<PageTabItem>, tab: K, onTab: (K) -> Unit, page: @Composable (K) -> Unit) {
  // The tab the pager rests on: it stays a page while it is shown, even once it takes no tap.
  var held by remember { mutableStateOf<K?>(null) }
  val enabled = items.map { it.enabled }
  val pages = remember(keys, enabled, held) { TabPages(keys, enabled, held) }
  val current by rememberUpdatedState(pages)
  val pager = rememberPagerState(initialPage = pages.initial(tab)) { current.size }
  val scope = rememberCoroutineScope()
  var restoring by remember { mutableStateOf(true) }
  LaunchedEffect(pages) {
    if (!restoring) return@LaunchedEffect
    val i = pages.pages.indexOf(tab)
    when {
      i >= 0 -> {
        if (i != pager.currentPage) pager.scrollToPage(i)
        restoring = false
      }
      // The tab kept is there and takes no tap: the first page instead.
      tab in keys -> {
        if (pager.currentPage != 0) pager.scrollToPage(0)
        restoring = false
      }
    }
  }
  LaunchedEffect(pager.isScrollInProgress) { if (pager.isScrollInProgress) restoring = false }
  val follow = remember { TabFollow(tab) }
  // Counts the scrolls the pager started that ended: the page it rests on is told then.
  var ended by remember { mutableIntStateOf(0) }
  // In the screen's scope, so a change of [tab] does not cancel it.
  val go = { to: Int ->
    restoring = false
    val run = follow.start()
    scope.launch {
      try {
        pager.animateScrollToPage(to)
      } finally {
        follow.end(run)
        ended++
      }
    }
  }
  // A tab the screen picks itself (a row of the Overview that opens the Resources tab) moves the pager there.
  LaunchedEffect(tab) { follow.pick(tab, current.pages, pager.currentPage, pager.isScrollInProgress)?.let { val _ = go(it) } }
  // By index alone: a list that just changed is read once the pager has placed its pages again.
  LaunchedEffect(pager.currentPage, restoring, ended) { if (!restoring) follow.report(current.pages.getOrNull(pager.currentPage))?.let(onTab) }
  LaunchedEffect(pager.settledPage) { held = current.pages.getOrNull(pager.settledPage) }
  if (keys.size > 1) {
    PageTabRow(items, pages.tabOf(pager.currentPage)) { i -> pages.pageOf(i).takeIf { it >= 0 }?.let { val _ = go(it) } }
  }
  // The pager draws the tab next to the one shown.
  HorizontalPager(pager, Modifier.weight(1f), beyondViewportPageCount = 1, verticalAlignment = Alignment.Top, key = { current.pages.getOrElse(it) { it } }) { i ->
    current.pages.getOrNull(i)?.let { page(it) }
  }
}

/**
 * How a [TabPager] tells a tab the screen picks from the pages it reports itself: [pick] gives
 * the page to scroll to for a tab the screen set, never for one the pager just told it, nor while
 * the pager moves (a swipe, a tab tapped); [report] gives what to tell the screen of the page
 * shown, nothing while a scroll the pager started ([start], [end]) runs, so the pages it crosses
 * do not cancel it.
 */
internal class TabFollow<K>(tab: K) {
  private var told: K = tab
  private var runs = 0
  private var going: Int? = null

  fun pick(tab: K, pages: List<K>, current: Int, scrolling: Boolean): Int? {
    if (tab == told || scrolling) return null
    val i = pages.indexOf(tab)
    if (i < 0) return null
    told = tab
    return i.takeIf { it != current }
  }

  fun start(): Int = (++runs).also { going = it }

  fun end(run: Int) {
    if (going == run) going = null
  }

  fun report(page: K?): K? {
    if (going != null || page == null) return null
    told = page
    return page
  }
}

/** Material's height of a tab with words only. */
private val TAB_HEIGHT = 48.dp

/** The glyph of a tab that holds an alert, at font 1.0, and the room between it and the words. */
private val ALERT_GLYPH = 12.dp

private val ALERT_GAP = 4.dp

/** Material's motion of a tab row, in ms: the indicator and the scroll move together. */
private const val MOTION = 250

private val WORD = Regex("""\S+""")
