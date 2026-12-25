package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ServerAddress
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.AddressField
import casa.nerds.lookout.ui.components.PaneDialog
import casa.nerds.lookout.ui.components.TextButton
import kotlinx.coroutines.launch

/**
 * Has [cluster] reached at another address than the one of its kubeconfig, which is not changed:
 * that of the computer it runs on, when the kubeconfig was written there, or the one of another
 * network.
 */
@Composable
internal fun AddressDialog(app: LookoutApplication, cluster: StoredCluster, onDismiss: () -> Unit) {
  var text by rememberSaveable(cluster.key) { mutableStateOf(cluster.server.orEmpty()) }
  val typed = ServerAddress.typed(text)
  val save = {
    if (typed != null) {
      if (typed != cluster.server) app.appScope.launch { app.setServer(cluster, typed) }
      onDismiss()
    }
  }
  PaneDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.cluster_address_change)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.cluster_address_text, cluster.address.orEmpty()), style = MaterialTheme.typography.bodyMedium)
        AddressField(text, { text = it }) { save() }
        cluster.address?.let { written -> TextButton(onClick = { text = written }, enabled = typed != written, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cluster_address_reset)) } }
      }
    },
    confirmButton = { TextButton(onClick = save, enabled = typed != null) { Text(stringResource(R.string.cluster_address_save)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.write_cancel)) } },
  )
}
