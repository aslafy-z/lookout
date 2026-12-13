package casa.nerds.lookout.navigation

import android.os.SystemClock
import android.view.ViewTreeObserver
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.core.view.WindowCompat
import casa.nerds.lookout.ui.components.inUseFill
import casa.nerds.lookout.ui.theme.LookoutTheme
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailDefaults
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuite
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldLayout
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.DemoTag
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.settings.ClusterPickRow
import casa.nerds.lookout.ui.settings.SettingsGear
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/**
 * The layout of the window as it is now: its size, and the fold it lies on. It follows a resize, a
 * turn and a fold. A window wide enough for two panes is not drawn, nor its panes composed, before
 * the system says where its fold is, at most [LAYOUT_WAIT_MS]: panes drawn first would part at
 * 400 dp, then at the fold.
 */
@Composable
fun rememberLargeScreen(): LargeScreen {
  val density = LocalDensity.current
  val size = LocalWindowInfo.current.containerSize
  val activity = LocalActivity.current
  // Null until the first layout of the window is read; then the fold it reports, if any. A layout
  // that does not come in time counts as no fold, so two panes never stay empty; the fold it then
  // reports moves them.
  val layout by
    produceState<WindowFold?>(if (activity == null) WindowFold(null) else null, activity) {
      if (activity == null) return@produceState
      val layouts = WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).map { WindowFold(it.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull()) }
      value = withTimeoutOrNull(LAYOUT_WAIT_MS) { layouts.first() } ?: WindowFold(null)
      layouts.collect { value = it }
    }
  val fold = layout?.feature
  val view = LocalView.current
  val held = remember { HeldDraw() }
  // Set once a layout with the fold read is composed: the frame drawn then has the panes in place.
  SideEffect { if (layout != null) held.known = true }
  val twoPanes = with(density) { LargeScreen.of(size.width.toDp(), size.height.toDp()).twoPanes }
  DisposableEffect(view, twoPanes) {
    if (held.known || !twoPanes) return@DisposableEffect onDispose {}
    val since = SystemClock.uptimeMillis()
    val hold = ViewTreeObserver.OnPreDrawListener { held.known || SystemClock.uptimeMillis() - since > LAYOUT_WAIT_MS }
    view.viewTreeObserver.addOnPreDrawListener(hold)
    onDispose { view.viewTreeObserver.removeOnPreDrawListener(hold) }
  }
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  return with(density) {
    val on =
      fold?.let {
        val vertical = it.orientation == FoldingFeature.Orientation.VERTICAL
        val (start, end) = if (vertical) it.bounds.left to it.bounds.right else it.bounds.top to it.bounds.bottom
        // A hinge that hides what is under it is a gap the panes keep clear of; a fold of one screen is a line.
        if (it.occlusionType == FoldingFeature.OcclusionType.FULL) Fold(vertical, start.toDp(), it.state == FoldingFeature.State.HALF_OPENED, (end - start).toDp())
        else Fold(vertical, ((start + end) / 2).toDp(), it.state == FoldingFeature.State.HALF_OPENED)
      }
    LargeScreen.of(size.width.toDp(), size.height.toDp(), on, rtl).let { it.copy(pending = layout == null && it.twoPanes) }
  }
}

/** The window's first layout as read: [feature] is its fold, null without one. */
private class WindowFold(val feature: FoldingFeature?)

/** Whether a layout of the window was composed: until then two panes are not drawn. */
private class HeldDraw {
  var known = false
}

/** The longest two panes wait for the window's layout, drawn or composed: it comes within about 300 ms, later on a slow cold start. */
private const val LAYOUT_WAIT_MS = 2000L

/**
 * The tabs around [content], where [screen] puts them: Material's choice on a phone, a bar under
 * a window too narrow for a rail and two panes, else a rail that names the cluster at its top
 * and holds Settings at its foot. While [switching], the rail shows the clusters to pick from in
 * a menu beside the one in use.
 */
@Composable
fun Navigation(screen: LargeScreen, current: TopLevel, onTab: (TopLevel) -> Unit, switching: Boolean, onSwitching: (Boolean) -> Unit, onSettings: () -> Unit, label: @Composable (String) -> Unit, content: @Composable () -> Unit) {
  val type =
    when (screen.nav) {
      NavPlace.PHONE -> NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo())
      NavPlace.BAR -> NavigationSuiteType.NavigationBar
      NavPlace.RAIL -> NavigationSuiteType.NavigationRail
    }
  // The color of the cluster in use, if it has one: the status bar and a line on the tabs' edge.
  val fill = inUseFill()
  Surface(color = NavigationSuiteScaffoldDefaults.containerColor, contentColor = NavigationSuiteScaffoldDefaults.contentColor) {
    Box {
    NavigationSuiteScaffoldLayout(
      navigationSuite = {
        if (screen.nav == NavPlace.RAIL) {
          Rail(current, onTab, switching, onSwitching, onSettings, label, fill)
        } else {
          NavigationSuite(layoutType = type, modifier = if (fill == null) Modifier else Modifier.edgeLine(fill, Edge.TOP)) {
            TopLevel.entries.forEach { tab ->
              item(selected = tab == current, onClick = { onTab(tab) }, icon = { Icon(painterResource(tab.icon), contentDescription = null) }, label = { label(stringResource(tab.label)) })
            }
          }
        }
      },
      layoutType = type,
    ) {
      val taken =
        when (type) {
          NavigationSuiteType.NavigationBar -> NavigationBarDefaults.windowInsets.only(WindowInsetsSides.Bottom)
          NavigationSuiteType.NavigationRail -> NavigationRailDefaults.windowInsets.only(WindowInsetsSides.Start)
          else -> WindowInsets(0, 0, 0, 0)
        }
      Box(Modifier.consumeWindowInsets(taken)) { content() }
    }
    fill?.let { StatusBarFill(it) }
    }
  }
}

/** The thickness of the cluster's line on the tabs' edge: drawn in the bar's own room, so nothing moves. */
private val EDGE_LINE = 3.dp

private enum class Edge { TOP, END }

/**
 * The cluster's [color] as a line on one edge of the tabs: the top of the bar, by the action bar
 * where every change starts, or the side of the rail along the panes. It stays where the window
 * has no status bar (a split screen, the lower window).
 */
private fun Modifier.edgeLine(color: Color, edge: Edge): Modifier =
  drawWithContent {
    drawContent()
    val thick = EDGE_LINE.toPx()
    when (edge) {
      Edge.TOP -> drawRect(color, size = Size(size.width, thick))
      Edge.END -> drawRect(color, topLeft = Offset(if (layoutDirection == LayoutDirection.Ltr) size.width - thick else 0f, 0f), size = Size(thick, size.height))
    }
  }

/**
 * The room of the status bar in the cluster's [fill], across the whole window, with white icons
 * on it; the theme's icons come back when the cluster has no color. Nothing where the window has
 * no status bar.
 */
@Composable
private fun StatusBarFill(fill: Color) {
  Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(fill))
  val window = LocalActivity.current?.window ?: return
  val view = LocalView.current
  val light = MaterialTheme.colorScheme.background.luminance() > 0.5f
  // The activity styles its bars again on a theme change and on a new configuration (a turn, a
  // fold): keyed on both, the fill's white icons are set again after it.
  val configuration = LocalConfiguration.current
  DisposableEffect(window, light, configuration) {
    WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
    onDispose { WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = light }
  }
}

/** The rail: the cluster in use, the tabs at mid-height where the hands hold a tablet, Settings at the foot. */
@Composable
private fun Rail(current: TopLevel, onTab: (TopLevel) -> Unit, switching: Boolean, onSwitching: (Boolean) -> Unit, onSettings: () -> Unit, label: @Composable (String) -> Unit, fill: Color?) {
  NavigationRail(header = { RailCluster(switching, onSwitching, onSettings) }, modifier = if (fill == null) Modifier else Modifier.edgeLine(fill, Edge.END)) {
    Spacer(Modifier.weight(1f))
    TopLevel.entries.forEach { tab ->
      NavigationRailItem(selected = tab == current, onClick = { onTab(tab) }, icon = { Icon(painterResource(tab.icon), contentDescription = null) }, label = { label(stringResource(tab.label)) })
    }
    Spacer(Modifier.weight(1f))
    SettingsGear(onClick = onSettings)
    Spacer(Modifier.height(12.dp))
  }
}

/** The least size of the cluster's name in the rail: a longer name is cut in its middle past it. */
private val RAIL_NAME_LEAST = 11.sp

/**
 * The cluster in use at the top of the rail: its name on one line, the Demo tag, and a
 * tap to switch. The clusters to pick from open in a menu beside it, by the finger that asked,
 * with the way to Settings ([onManage]) at its foot.
 */
@Composable
private fun RailCluster(switching: Boolean, onSwitching: (Boolean) -> Unit, onManage: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val onClick = { onSwitching(true) }
  val name = clusterName(cluster)
  val says = stringResource(R.string.rail_cluster, name)
  // The menu hangs from the cluster itself and opens beside it, over the list.
  Box {
    Column(
      Modifier.padding(top = 8.dp).width(LargeScreen.RAIL_WIDTH - 8.dp).clip(Corners.card).clickable(onClick = onClick).clearAndSetSemantics {
        contentDescription = says
        role = Role.Button
      }.padding(vertical = 8.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      // The circle takes the cluster's color, as Now's pill does.
      val fill = inUseFill()
      Surface(shape = Corners.pill, color = fill ?: MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.size(40.dp)) {
        Box(contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_fleet), contentDescription = null, tint = if (fill != null) LookoutTheme.colors.onClusterFill else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
      }
      Spacer(Modifier.height(4.dp))
      // One line: smaller down to a floor, then cut in its middle; the menu names it whole.
      val style = MaterialTheme.typography.labelSmall
      BasicText(
        name,
        Modifier.padding(horizontal = 4.dp),
        style = style.copy(fontFamily = Mono, textAlign = TextAlign.Center, color = LocalContentColor.current),
        maxLines = 1,
        overflow = TextOverflow.MiddleEllipsis,
        autoSize = TextAutoSize.StepBased(minFontSize = RAIL_NAME_LEAST, maxFontSize = style.fontSize),
      )
      if (cluster.demo) {
        Spacer(Modifier.height(4.dp))
        DemoTag()
      }
    }
    ClusterMenu(switching, { onSwitching(false) }, onManage, DpOffset(LargeScreen.RAIL_WIDTH, -SWITCHER_RISE))
  }
}

/**
 * The clusters to pick from, in a menu that hangs from what was tapped ([offset] from it), with
 * the way to Settings ([onManage]) at its foot: the rail's cluster, and the pill of a list beside
 * a page, where a sheet across the window would cross a fold.
 */
@Composable
fun ClusterMenu(expanded: Boolean, onDismiss: () -> Unit, onManage: () -> Unit, offset: DpOffset = DpOffset.Zero) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val switch = LocalClusterSwitch.current
  DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, offset = offset, shape = Corners.card) {
    Column(Modifier.width(SWITCHER_WIDTH).padding(horizontal = 8.dp)) {
      Text(stringResource(R.string.now_switch_cluster), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp))
      clusters.forEach { c ->
        ClusterPickRow(c, c == cluster) {
          switch(c)
          onDismiss()
        }
      }
      TextButton(
        onClick = {
          onDismiss()
          onManage()
        },
        modifier = Modifier.heightIn(min = 48.dp),
      ) {
        Text(stringResource(R.string.now_manage_clusters))
      }
    }
  }
}

/** The width of the cluster menu: a list row as on a phone. */
private val SWITCHER_WIDTH = 360.dp

/** How far the menu rises from under the cluster to stand beside it. */
private val SWITCHER_RISE = 96.dp
