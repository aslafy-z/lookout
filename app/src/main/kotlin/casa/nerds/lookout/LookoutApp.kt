package casa.nerds.lookout

import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.Events
import casa.nerds.lookout.navigation.Fleet
import casa.nerds.lookout.navigation.IntegrationsKey
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.MachinesKey
import casa.nerds.lookout.navigation.Now
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Orbit
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.navigation.SitesKey
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.events.EventsScreen
import casa.nerds.lookout.ui.fleet.FleetScreen
import casa.nerds.lookout.ui.integrations.AlertsScreen
import casa.nerds.lookout.ui.integrations.ArgoAppScreen
import casa.nerds.lookout.ui.integrations.ArgoAppsScreen
import casa.nerds.lookout.ui.integrations.CephScreen
import casa.nerds.lookout.ui.integrations.IntegrationsScreen
import casa.nerds.lookout.ui.logs.LogsScreen
import casa.nerds.lookout.ui.machines.EtcdScreen
import casa.nerds.lookout.ui.machines.MachineScreen
import casa.nerds.lookout.ui.machines.MachinesScreen
import casa.nerds.lookout.ui.machines.SitesScreen
import casa.nerds.lookout.ui.now.NowScreen
import casa.nerds.lookout.ui.objects.ObjectScreen
import casa.nerds.lookout.ui.orbit.OrbitScreen
import casa.nerds.lookout.ui.search.SearchScreen

@Composable
fun LookoutApp() {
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
    NavDisplay(
      backStack = backStack,
      onBack = { backStack.removeLastOrNull() },
      // View models live as long as their screen is on the stack, so a screen opened again
      // (Search after a cluster switch, say) starts fresh.
      entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
      entryProvider =
        entryProvider {
          entry<Now> { NowScreen(openTab = open, navigate = navigate) }
          entry<Orbit> { OrbitScreen(navigate = navigate) }
          entry<Events> { EventsScreen(onOpenFleet = { open(TopLevel.FLEET) }) }
          entry<Fleet> { FleetScreen(navigate = navigate) }
          entry<ObjectKey> { key -> ObjectScreen(key, onBack = back, navigate = navigate, openTab = open) }
          entry<LogsKey> { key -> LogsScreen(key, onBack = back) }
          entry<SearchKey> { key -> SearchScreen(key.query, onBack = back, navigate = navigate) }
          entry<IntegrationsKey> { IntegrationsScreen(onBack = back, navigate = navigate) }
          entry<AlertsKey> { AlertsScreen(onBack = back, navigate = navigate) }
          entry<ArgoAppsKey> { ArgoAppsScreen(onBack = back, navigate = navigate) }
          entry<ArgoAppKey> { key -> ArgoAppScreen(key, onBack = back, navigate = navigate) }
          entry<CephKey> { CephScreen(onBack = back) }
          entry<MachineKey> { key -> MachineScreen(key, onBack = back) }
          entry<EtcdKey> { key -> EtcdScreen(key, onBack = back) }
          entry<SitesKey> { SitesScreen(onBack = back, navigate = navigate) }
          entry<MachinesKey> { MachinesScreen(onOpenFleet = { open(TopLevel.FLEET) }, navigate = navigate, onBack = back) }
        },
    )
  }
}
