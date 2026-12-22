package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.LocalClusterSwitch
import casa.nerds.lookout.navigation.SettingsKey
import casa.nerds.lookout.ui.components.FilledTonalButton

/**
 * The clusters to switch between, the same in the sheet of a phone and in the menu of a large
 * screen: a tap puts one in use, its pencil opens its page, and the button at the foot goes to
 * Settings, where one is added. [onLeave] closes what holds the list, before anything opens.
 */
@Composable
fun ClusterSwitch(onLeave: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val switch = LocalClusterSwitch.current
  val open = { key: NavKey ->
    onLeave()
    navigate(key)
  }
  Column {
    clusters.forEach { c ->
      ClusterPickRow(c, c == selected, onEdit = { open(ClusterKey(c.key)) }) {
        switch(c)
        onLeave()
      }
    }
    FilledTonalButton(onClick = { open(SettingsKey) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp)) {
      Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(20.dp))
      Spacer(Modifier.width(8.dp))
      Text(stringResource(R.string.settings_add_cluster))
    }
  }
}
