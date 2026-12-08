package casa.nerds.lookout.navigation

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.DemoTag
import casa.nerds.lookout.ui.components.breakable
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.settings.SettingsGear
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/** The layout of the window as it is now: its size, and the fold it lies on. It follows a resize, a turn and a fold. */
@Composable
fun rememberLargeScreen(): LargeScreen {
  val density = LocalDensity.current
  val size = LocalWindowInfo.current.containerSize
  val activity = LocalActivity.current
  val fold by
    produceState<FoldingFeature?>(null, activity) {
      if (activity != null) WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).collect { value = it.displayFeatures.filterIsInstance<FoldingFeature>().firstOrNull() }
    }
  return with(density) {
    val on =
      fold?.let {
        val vertical = it.orientation == FoldingFeature.Orientation.VERTICAL
        val middle = if (vertical) (it.bounds.left + it.bounds.right) / 2 else (it.bounds.top + it.bounds.bottom) / 2
        Fold(vertical, middle.toDp(), it.state == FoldingFeature.State.HALF_OPENED)
      }
    LargeScreen.of(size.width.toDp(), size.height.toDp(), on)
  }
}

/**
 * The tabs around [content], where [screen] puts them: Material's choice on a phone, a bar under
 * a window too narrow for a rail and two panes, else a rail that names the cluster at its top
 * ([onCluster] switches it) and holds Settings at its foot.
 */
@Composable
fun Navigation(screen: LargeScreen, current: TopLevel, onTab: (TopLevel) -> Unit, onCluster: () -> Unit, onSettings: () -> Unit, label: @Composable (String) -> Unit, content: @Composable () -> Unit) {
  val type =
    when (screen.nav) {
      NavPlace.PHONE -> NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo())
      NavPlace.BAR -> NavigationSuiteType.NavigationBar
      NavPlace.RAIL -> NavigationSuiteType.NavigationRail
    }
  Surface(color = NavigationSuiteScaffoldDefaults.containerColor, contentColor = NavigationSuiteScaffoldDefaults.contentColor) {
    NavigationSuiteScaffoldLayout(
      navigationSuite = {
        if (screen.nav == NavPlace.RAIL) {
          Rail(current, onTab, onCluster, onSettings, label)
        } else {
          NavigationSuite(layoutType = type) {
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
  }
}

/** The rail: the cluster in use, the tabs at mid-height where the hands hold a tablet, Settings at the foot. */
@Composable
private fun Rail(current: TopLevel, onTab: (TopLevel) -> Unit, onCluster: () -> Unit, onSettings: () -> Unit, label: @Composable (String) -> Unit) {
  NavigationRail(header = { RailCluster(onCluster) }) {
    Spacer(Modifier.weight(1f))
    TopLevel.entries.forEach { tab ->
      NavigationRailItem(selected = tab == current, onClick = { onTab(tab) }, icon = { Icon(painterResource(tab.icon), contentDescription = null) }, label = { label(stringResource(tab.label)) })
    }
    Spacer(Modifier.weight(1f))
    SettingsGear(onClick = onSettings)
    Spacer(Modifier.height(12.dp))
  }
}

/** The cluster in use at the top of the rail: its name on two lines at most, the Demo tag, and a tap to switch. */
@Composable
private fun RailCluster(onClick: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return
  val name = clusterName(cluster)
  val says = stringResource(R.string.rail_cluster, name)
  Column(
    Modifier.padding(top = 8.dp).width(LargeScreen.RAIL_WIDTH - 8.dp).clip(Corners.card).clickable(onClick = onClick).clearAndSetSemantics {
      contentDescription = says
      role = Role.Button
    }.padding(vertical = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Surface(shape = Corners.pill, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.size(40.dp)) {
      Box(contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_fleet), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp)) }
    }
    Spacer(Modifier.height(4.dp))
    Text(breakable(name), fontFamily = Mono, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    if (cluster.demo) {
      Spacer(Modifier.height(4.dp))
      DemoTag()
    }
  }
}
