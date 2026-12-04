package casa.nerds.lookout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import casa.nerds.lookout.navigation.Events
import casa.nerds.lookout.navigation.Fleet
import casa.nerds.lookout.navigation.Now
import casa.nerds.lookout.navigation.Orbit
import casa.nerds.lookout.navigation.TopLevel
import casa.nerds.lookout.ui.events.EventsScreen
import casa.nerds.lookout.ui.fleet.FleetScreen
import casa.nerds.lookout.ui.machines.MachinesScreen

@Composable
fun LookoutApp() {
  val backStack = rememberNavBackStack(Now)
  val current = TopLevel.entries.firstOrNull { it.key == backStack.firstOrNull() } ?: TopLevel.NOW
  // A tab switch starts a fresh stack: Back from a tab root leaves the app.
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
      entryProvider =
        entryProvider {
          entry<Now> { Placeholder(R.string.tab_now, R.string.placeholder_now) }
          entry<Orbit> { MachinesScreen(onOpenFleet = { open(TopLevel.FLEET) }) }
          entry<Events> { EventsScreen(onOpenFleet = { open(TopLevel.FLEET) }) }
          entry<Fleet> { FleetScreen() }
        },
    )
  }
}

/** Stands in for a tab until its screen is built. */
@Composable
private fun Placeholder(title: Int, body: Int) {
  Column(
    modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 24.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(stringResource(title), style = MaterialTheme.typography.headlineLarge)
    Text(
      stringResource(body),
      style = MaterialTheme.typography.bodyLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}
