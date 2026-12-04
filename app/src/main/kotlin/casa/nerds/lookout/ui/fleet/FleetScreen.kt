package casa.nerds.lookout.ui.fleet

import android.content.ClipboardManager
import android.net.Uri
import casa.nerds.lookout.store.PastedConfig
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.ui.res.pluralStringResource
import casa.nerds.lookout.store.StoredTalos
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
  val talosConfigs by app.talos.configs.collectAsStateWithLifecycle()
  val pairs by app.talos.pairs.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  val clipboard = remember { context.getSystemService(ClipboardManager::class.java) }
  var notice by remember { mutableStateOf<String?>(null) }
  var pairing by remember { mutableStateOf<StoredCluster?>(null) }
  var removing by remember { mutableStateOf<StoredCluster?>(null) }
  // The cluster a talosconfig being picked will be paired with.
  var importFor by remember { mutableStateOf<String?>(null) }

  suspend fun read(uri: Uri) = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }

  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
      if (uri == null) return@rememberLauncherForActivityResult
      scope.launch {
        notice =
          try {
            val found = app.clusters.import(read(uri))
            context.resources.getQuantityString(R.plurals.fleet_imported, found.size, found.size)
          } catch (e: Exception) {
            context.getString(R.string.fleet_import_failed, e.message ?: e::class.simpleName)
          }
      }
    }

  val talosPicker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
      val target = importFor
      importFor = null
      if (uri == null) return@rememberLauncherForActivityResult
      scope.launch {
        notice =
          try {
            val found = app.talos.import(read(uri), target)
            context.resources.getQuantityString(R.plurals.fleet_talos_imported, found.size, found.size)
          } catch (e: Exception) {
            context.getString(R.string.fleet_import_failed, e.message ?: e::class.simpleName)
          }
      }
    }

  // Read only on a tap, never on its own: the clipboard may hold anything.
  fun paste() {
    val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    scope.launch {
      notice =
        try {
          when (PastedConfig.of(text)) {
            PastedConfig.KUBECONFIG -> app.clusters.import(text).let { context.resources.getQuantityString(R.plurals.fleet_imported, it.size, it.size) }
            PastedConfig.TALOSCONFIG -> app.talos.import(text, selected?.key).let { context.resources.getQuantityString(R.plurals.fleet_talos_imported, it.size, it.size) }
            PastedConfig.UNKNOWN -> context.getString(R.string.fleet_paste_unknown)
          }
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
      Text(stringResource(R.string.fleet_paste_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
      OutlinedButton(onClick = ::paste) { Text(stringResource(R.string.fleet_paste)) }
    }
    notice?.let {
      Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (clusters.isEmpty()) {
        item { Text(stringResource(R.string.fleet_empty), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp)) }
      }
      items(clusters, key = { it.key }) { cluster ->
        ClusterCard(
          cluster,
          isSelected = cluster == selected,
          talos = talosConfigs.firstOrNull { it.key == pairs[cluster.key] },
          onSelect = { app.clusters.select(cluster) },
          onPair = { pairing = cluster },
          onRemove = { removing = cluster },
        )
      }
      item {
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(stringResource(R.string.fleet_talosconfigs), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
          OutlinedButton(onClick = {
            importFor = selected?.key
            talosPicker.launch(arrayOf("*/*"))
          }) { Text(stringResource(R.string.fleet_import_talos)) }
        }
      }
      if (talosConfigs.isEmpty()) {
        item { Text(stringResource(R.string.fleet_talos_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
      items(talosConfigs.groupBy { it.fileId }.toList(), key = { "t-${it.first}" }) { (fileId, contexts) ->
        TalosFile(contexts, usersOf = { t -> clusters.filter { pairs[it.key] == t.key }.map { it.context } }) { scope.launch { app.talos.remove(fileId) } }
      }
    }
  }

  pairing?.let { cluster ->
    PairDialog(
      cluster,
      talosConfigs,
      current = pairs[cluster.key],
      onPick = { key ->
        app.talos.pair(cluster.key, key)
        pairing = null
      },
      onImport = {
        importFor = cluster.key
        pairing = null
        talosPicker.launch(arrayOf("*/*"))
      },
      onDismiss = { pairing = null },
    )
  }
  removing?.let { cluster ->
    val sameFile = clusters.filter { it.fileId == cluster.fileId }.map { it.context }
    AlertDialog(
      onDismissRequest = { removing = null },
      title = { Text(stringResource(R.string.fleet_remove_title, cluster.context)) },
      text = { Text(pluralStringResource(R.plurals.fleet_remove_text, sameFile.size, sameFile.size, sameFile.joinToString())) },
      confirmButton = {
        TextButton(onClick = {
          removing = null
          scope.launch { app.removeKubeconfig(cluster.fileId) }
        }) { Text(stringResource(R.string.fleet_remove), color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.write_cancel)) } },
    )
  }
}

@Composable
private fun ClusterCard(cluster: StoredCluster, isSelected: Boolean, talos: StoredTalos?, onSelect: () -> Unit, onPair: () -> Unit, onRemove: () -> Unit) {
  val usable = cluster.problem == null
  Surface(
    onClick = onSelect,
    enabled = usable,
    shape = RoundedCornerShape(24.dp),
    color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
    border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(cluster.context, style = MaterialTheme.typography.titleMedium)
      Text(
        cluster.problem ?: cluster.server.orEmpty(),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = if (usable) Mono else null,
        color = if (usable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
      )
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          talos?.let { stringResource(R.string.fleet_talos_paired, it.context) } ?: stringResource(R.string.fleet_talos_unpaired),
          style = MaterialTheme.typography.bodySmall,
          color = if (talos != null) LookoutTheme.colors.onMachineContainer else LookoutTheme.colors.textTertiary,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onPair) { Text(stringResource(if (talos == null) R.string.fleet_pair else R.string.fleet_change)) }
        TextButton(onClick = onRemove) { Text(stringResource(R.string.fleet_remove), color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
    }
  }
}

/** One imported talosconfig file with its contexts; removing it removes them all. */
@Composable
private fun TalosFile(contexts: List<StoredTalos>, usersOf: (StoredTalos) -> List<String>, onRemove: () -> Unit) {
  Surface(shape = RoundedCornerShape(20.dp), color = LookoutTheme.colors.machineContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        contexts.forEach { t ->
          val users = usersOf(t)
          Column {
            Text(t.context, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.onMachineContainer)
            Text(
              t.problem ?: listOfNotNull(t.endpoints.joinToString().ifEmpty { stringResource(R.string.fleet_talos_no_endpoint) }, users.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.fleet_talos_used_by, it.joinToString()) }).joinToString(" · "),
              style = MaterialTheme.typography.bodySmall,
              color = if (t.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
      TextButton(onClick = onRemove) { Text(stringResource(R.string.fleet_remove), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
  }
}

@Composable
private fun PairDialog(cluster: StoredCluster, configs: List<StoredTalos>, current: String?, onPick: (String?) -> Unit, onImport: () -> Unit, onDismiss: () -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.fleet_pair_title, cluster.context)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.fleet_pair_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        configs.filter { it.problem == null }.forEach { t ->
          Row(Modifier.fillMaxWidth().clickable { onPick(t.key) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = t.key == current, onClick = { onPick(t.key) })
            Column {
              Text(t.context, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
              Text(t.endpoints.joinToString().ifEmpty { stringResource(R.string.fleet_talos_no_endpoint) }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
        if (current != null) TextButton(onClick = { onPick(null) }) { Text(stringResource(R.string.fleet_unpair)) }
      }
    },
    confirmButton = { TextButton(onClick = onImport) { Text(stringResource(R.string.fleet_import_talos)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.write_cancel)) } },
  )
}
