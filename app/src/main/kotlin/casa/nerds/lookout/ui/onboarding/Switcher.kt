package casa.nerds.lookout.ui.onboarding

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.LocalClusterSwitch
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.settings.ClusterPickRow

/**
 * The clusters to switch to (CS1), in the sheet of Now's pill and the rail's menu: a tap on a row
 * puts it in use, its pencil opens its settings ([onEdit]), and "Add a cluster" at the foot opens
 * the wizard ([onSettings] on main's flow "0", which adds from Settings). [onLeave] closes the
 * sheet or menu first.
 */
@Composable
fun SwitcherList(onLeave: () -> Unit, onEdit: (StoredCluster) -> Unit, onSettings: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val option by OnboardingDesign.option.collectAsStateWithLifecycle()
  val switch = LocalClusterSwitch.current
  Column {
    clusters.forEach { c ->
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
          ClusterPickRow(c, c == selected) {
            switch(c)
            onLeave()
          }
        }
        IconButton(onClick = {
          onLeave()
          onEdit(c)
        }) {
          Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.aw_edit_cluster, clusterName(c)), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        }
      }
    }
    FilledTonalButton(
      onClick = {
        onLeave()
        if (option == "0") onSettings() else OnboardingDesign.wizard.value = true
      },
      modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
    ) {
      Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(20.dp))
      Spacer(Modifier.width(8.dp))
      Text(stringResource(R.string.settings_add_cluster))
    }
  }
}

/** Design study AW1, at the top of Settings: which flow the first run and "Add a cluster" show, and the first run again. */
@Composable
fun DesignChoice(onShow: () -> Unit) {
  val option by OnboardingDesign.option.collectAsStateWithLifecycle()
  Column(Modifier.padding(horizontal = 4.dp)) {
    Text(stringResource(R.string.aw_design_title), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.aw_design_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
      OnboardingDesign.options.forEach { o ->
        val label =
          when (o) {
            "A" -> R.string.aw_design_a
            "B" -> R.string.aw_design_b
            "C" -> R.string.aw_design_c
            else -> R.string.aw_design_main
          }
        androidx.compose.material3.FilterChip(selected = o == option, onClick = { OnboardingDesign.option.value = o }, label = { Text(stringResource(label)) })
      }
    }
    casa.nerds.lookout.ui.components.TextButton(onClick = onShow, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.aw_design_show)) }
  }
}
