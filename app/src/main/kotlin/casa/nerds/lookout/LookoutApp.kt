package casa.nerds.lookout

import androidx.activity.BackEventCompat
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.Events
import casa.nerds.lookout.navigation.IntegrationsKey
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.MachinesKey
import casa.nerds.lookout.navigation.Now
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Orbit
import casa.nerds.lookout.navigation.Search
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.navigation.SettingsKey
import casa.nerds.lookout.navigation.SitesKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.navigation.TalosLogKey
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.events.EventsScreen
import casa.nerds.lookout.ui.integrations.AlertsScreen
import casa.nerds.lookout.ui.integrations.ArgoAppScreen
import casa.nerds.lookout.ui.integrations.ArgoAppsScreen
import casa.nerds.lookout.ui.integrations.CephScreen
import casa.nerds.lookout.ui.integrations.IntegrationsScreen
import casa.nerds.lookout.ui.lock.LockScreen
import casa.nerds.lookout.ui.logs.LogsScreen
import casa.nerds.lookout.ui.machines.EtcdScreen
import casa.nerds.lookout.ui.machines.MachineScreen
import casa.nerds.lookout.ui.machines.MachinesScreen
import casa.nerds.lookout.ui.machines.SitesScreen
import casa.nerds.lookout.ui.machines.TalosLogScreen
import casa.nerds.lookout.ui.now.NowScreen
import casa.nerds.lookout.ui.objects.ObjectScreen
import casa.nerds.lookout.ui.orbit.OrbitScreen
import casa.nerds.lookout.ui.search.SearchScreen
import casa.nerds.lookout.ui.settings.SettingsScreen
import casa.nerds.lookout.ui.settings.TalosScreen

@Composable
fun LookoutApp() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val backStack = rememberNavBackStack(Now)
  // The root of the stack is always a tab; detail screens are pushed on top of it.
  val current = TopLevel.entries.firstOrNull { it.key == backStack.firstOrNull() } ?: TopLevel.NOW
  // A tab switch starts a fresh stack: Back from a tab root leaves the app.
  val navigate: (NavKey) -> Unit = { backStack.add(it) }
  val back: () -> Unit = { backStack.removeLastOrNull() }
  val open: (TopLevel) -> Unit = { tab ->
    if (tab != current) {
      backStack.clear()
      backStack.add(tab.key)
    }
  }

  val locked by app.lock.locked.collectAsStateWithLifecycle()
  Box(Modifier.fillMaxSize()) {
    NavigationSuiteScaffold(
      navigationSuiteItems = {
        TopLevel.entries.forEach { tab ->
          item(
            selected = tab == current,
            onClick = { open(tab) },
            icon = { Icon(painterResource(tab.icon), contentDescription = null) },
            label = { Text(stringResource(tab.label)) },
          )
        }
      }
    ) {
      // Every text can be long-pressed, selected and copied: names, messages, log lines, YAML.
      SelectionContainer {
        NavDisplay(
          backStack = backStack,
          onBack = { backStack.removeLastOrNull() },
          // View models live as long as their screen is on the stack, so a screen opened again
          // (Search after a cluster switch, say) starts fresh.
          entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator(), OpaqueScreen),
          transitionSpec = { if (targetState.entries.size == 1) switchTab() else push() },
          popTransitionSpec = { pop() },
          predictivePopTransitionSpec = { edge -> predictivePop(edge) },
          entryProvider =
            entryProvider {
              entry<Now> { NowScreen(openTab = open, navigate = navigate) }
              entry<Orbit> { OrbitScreen(navigate = navigate) }
              entry<Events> { EventsScreen(onOpenSettings = { navigate(SettingsKey) }, navigate = navigate) }
              entry<Search> { SearchScreen("", onBack = null, navigate = navigate) }
              entry<SettingsKey> { SettingsScreen(onBack = back, navigate = navigate) }
              entry<TalosKey> { TalosScreen(onBack = back, navigate = navigate) }
              entry<ObjectKey> { key -> ObjectScreen(key, onBack = back, navigate = navigate, openTab = open) }
              entry<LogsKey> { key -> LogsScreen(key, onBack = back) }
              entry<SearchKey> { key -> SearchScreen(key.query, onBack = back, navigate = navigate) }
              entry<IntegrationsKey> { IntegrationsScreen(onBack = back, navigate = navigate) }
              entry<AlertsKey> { AlertsScreen(onBack = back, navigate = navigate) }
              entry<ArgoAppsKey> { ArgoAppsScreen(onBack = back, navigate = navigate) }
              entry<ArgoAppKey> { key -> ArgoAppScreen(key, onBack = back, navigate = navigate) }
              entry<CephKey> { CephScreen(onBack = back) }
              entry<MachineKey> { key -> MachineScreen(key, onBack = back, navigate = navigate) }
              entry<TalosLogKey> { key -> TalosLogScreen(key, onBack = back) }
              entry<EtcdKey> { key -> EtcdScreen(key, onBack = back) }
              entry<SitesKey> { SitesScreen(onBack = back, navigate = navigate) }
              entry<MachinesKey> { MachinesScreen(onOpenSettings = { navigate(TalosKey) }, navigate = navigate, onBack = back) }
            },
        )
      }
    }
    if (locked) LockScreen()
  }
}

/**
 * Every screen paints its own background, so while the back gesture previews the screen behind,
 * the two never show through each other.
 */
private val OpaqueScreen =
  NavEntryDecorator<NavKey>(
    decorate = { entry ->
      // Corners round while a screen moves (opening, closing, following the back gesture).
      val corner by LocalNavAnimatedContentScope.current.transition.animateDp(label = "corner") { if (it == EnterExitState.Visible) 0.dp else 28.dp }
      Box(Modifier.fillMaxSize().clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.background)) { entry.Content() }
    }
  )

// A screen opened slides in from the right over the one it leaves, which drifts left and dims;
// going back, by button or by following the back gesture, plays it in reverse. Tabs cross-fade.
private fun push(): ContentTransform =
  (slideInHorizontally { it } togetherWith slideOutHorizontally { -it / 4 } + fadeOut(targetAlpha = DIMMED))

private fun pop(): ContentTransform =
  // The screen leaving stays on top while the one behind comes back from under it.
  ContentTransform(slideInHorizontally { -it / 4 } + fadeIn(initialAlpha = DIMMED), slideOutHorizontally { it }, targetContentZIndex = -1f)

/**
 * The back gesture as Gmail and Messages play it (Material predictive back): the screen shrinks
 * to 90 %, rounds its corners and shifts away from the edge being swiped, over the screen behind,
 * dimmed; let go and it fades out, cancel and it comes back.
 */
private fun predictivePop(edge: Int): ContentTransform {
  val away = if (edge == BackEventCompat.EDGE_LEFT) 1 else -1
  return ContentTransform(
    fadeIn(tween(GESTURE_MS), initialAlpha = DIMMED),
    scaleOut(tween(GESTURE_MS), targetScale = 0.9f) +
      slideOutHorizontally(tween(GESTURE_MS)) { away * it / 12 } +
      // Opaque while it follows the finger; gone only at the very end of the commit.
      fadeOut(keyframes { durationMillis = GESTURE_MS; 1f at GESTURE_MS * 4 / 5 }),
    targetContentZIndex = -1f,
  )
}

private const val GESTURE_MS = 300

private fun switchTab(): ContentTransform = fadeIn() togetherWith fadeOut()

private const val DIMMED = 0.5f
