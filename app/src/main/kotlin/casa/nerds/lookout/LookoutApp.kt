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

@Composable
fun LookoutApp() {
  val backStack = rememberNavBackStack(Now)
  val current = TopLevel.entries.firstOrNull { it.key == backStack.firstOrNull() } ?: TopLevel.NOW

  NavigationSuiteScaffold(
    navigationSuiteItems = {
      TopLevel.entries.forEach { tab ->
        item(
          selected = tab == current,
          onClick = {
            // A tab switch starts a fresh stack: Back from a tab root leaves the app.
            if (tab != current) {
              backStack.clear()
              backStack.add(tab.key)
            }
          },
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
          entry<Orbit> { Placeholder(R.string.tab_orbit, R.string.placeholder_orbit) }
          entry<Events> { Placeholder(R.string.tab_events, R.string.placeholder_events) }
          entry<Fleet> { Placeholder(R.string.tab_fleet, R.string.placeholder_fleet) }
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
