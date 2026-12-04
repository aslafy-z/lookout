package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.navigation.MachinesKey
import casa.nerds.lookout.store.StoredTalos
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch

/**
 * The Talos integration of the cluster in use: whether its nodes run Talos, which talosconfig
 * context reaches their API, and the talosconfigs kept on this phone.
 */
@Composable
fun TalosScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster by app.clusters.selected.collectAsStateWithLifecycle()
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val pairs by app.talos.pairs.collectAsStateWithLifecycle()
  val configs by app.talos.configs.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  var notice by remember { mutableStateOf<String?>(null) }
  val imports = rememberConfigImports { notice = it }
  val key = cluster?.key
  val paired = configs.firstOrNull { it.key == pairs[key] }
  val detected = found.orEmpty().firstOrNull { it.kind == IntegrationKind.TALOS }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader("Talos", cluster?.context, onBack)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      item {
        Text(
          detected?.detail ?: stringResource(R.string.talos_not_detected),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(horizontal = 4.dp),
        )
      }
      notice?.let { item { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) } }

      item { Section(stringResource(R.string.talos_api)) }
      item {
        Surface(shape = RoundedCornerShape(20.dp), color = LookoutTheme.colors.machineContainer, modifier = Modifier.fillMaxWidth()) {
          Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (paired != null) {
              Text(paired.context, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, color = LookoutTheme.colors.onMachineContainer)
              Text(endpoints(paired), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
              Text(stringResource(R.string.talos_unpaired), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.onMachineContainer)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              FilledTonalButton(onClick = { imports.pickTalosconfig(key) }, enabled = key != null) { Text(stringResource(R.string.talos_add_file)) }
              OutlinedButton(onClick = { imports.paste(key) }, enabled = key != null) { Text(stringResource(R.string.fleet_paste)) }
            }
            if (paired != null) TextButton(onClick = { navigate(MachinesKey) }) { Text(stringResource(R.string.talos_open_machines)) }
          }
        }
      }

      if (configs.isNotEmpty()) {
        item { Section(stringResource(R.string.talos_on_phone)) }
        item { Text(stringResource(R.string.talos_pick), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
        items(configs.groupBy { it.fileId }.toList(), key = { it.first }) { (fileId, contexts) ->
          Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                contexts.forEach { t ->
                  Row(Modifier.fillMaxWidth().clickable(enabled = key != null && t.problem == null) { app.talos.pair(key!!, t.key) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = t.key == paired?.key, onClick = { app.talos.pair(key!!, t.key) }, enabled = key != null && t.problem == null)
                    Column {
                      Text(t.context, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
                      Text(t.problem ?: endpoints(t), style = MaterialTheme.typography.bodySmall, color = if (t.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                  }
                }
              }
              TextButton(onClick = { scope.launch { app.talos.remove(fileId) } }) { Text(stringResource(R.string.fleet_remove), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
          }
        }
        if (paired != null && key != null) item { TextButton(onClick = { app.talos.pair(key, null) }) { Text(stringResource(R.string.fleet_unpair)) } }
      }
    }
  }
}

@Composable
private fun endpoints(t: StoredTalos) = t.endpoints.joinToString().ifEmpty { stringResource(R.string.fleet_talos_no_endpoint) }
