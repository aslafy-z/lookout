package casa.nerds.lookout.ui.fleet

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.navigation.IntegrationsKey
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun FleetScreen(navigate: (NavKey) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val talos by app.talos.context.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  var notice by remember { mutableStateOf<String?>(null) }

  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
      if (uri == null) return@rememberLauncherForActivityResult
      scope.launch {
        notice =
          try {
            val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
            val found = app.clusters.import(text)
            context.resources.getQuantityString(R.plurals.fleet_imported, found.size, found.size)
          } catch (e: Exception) {
            context.getString(R.string.fleet_import_failed, e.message ?: e::class.simpleName)
          }
      }
    }

  val talosPicker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
      if (uri == null) return@rememberLauncherForActivityResult
      scope.launch {
        notice =
          try {
            val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
            val resolved = app.talos.import(text)
            context.getString(R.string.fleet_talos_current, resolved.name, resolved.endpoints.joinToString())
          } catch (e: Exception) {
            context.getString(R.string.fleet_import_failed, e.message ?: e::class.simpleName)
          }
      }
    }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.tab_fleet), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
      if (selected != null) TextButton(onClick = { navigate(IntegrationsKey) }) { Text(stringResource(R.string.fleet_integrations)) }
      Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.fleet_import)) }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(
        talos?.let { stringResource(R.string.fleet_talos_current, it.name, it.endpoints.joinToString()) } ?: stringResource(R.string.fleet_talos_none),
        style = MaterialTheme.typography.bodyMedium,
        color = LookoutTheme.colors.onMachineContainer,
        modifier = Modifier.weight(1f),
      )
      OutlinedButton(onClick = { talosPicker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.fleet_import_talos)) }
    }
    notice?.let {
      Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
    }
    if (clusters.isEmpty()) {
      Text(
        stringResource(R.string.fleet_empty),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(20.dp),
      )
    } else {
      LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(clusters, key = { "${it.fileId}/${it.context}" }) { cluster ->
          ClusterCard(cluster, isSelected = cluster == selected, onSelect = { app.clusters.select(cluster) })
        }
      }
    }
  }
}

@Composable
private fun ClusterCard(cluster: StoredCluster, isSelected: Boolean, onSelect: () -> Unit) {
  val usable = cluster.problem == null
  Surface(
    onClick = onSelect,
    enabled = usable,
    shape = RoundedCornerShape(24.dp),
    color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
    border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(cluster.context, style = MaterialTheme.typography.titleMedium)
      Text(
        cluster.problem ?: cluster.server.orEmpty(),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = if (usable) Mono else null,
        color = if (usable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
      )
    }
  }
}
