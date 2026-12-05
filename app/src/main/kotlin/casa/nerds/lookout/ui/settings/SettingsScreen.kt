package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.navigation.IntegrationsKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.lock.LockSettings
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch

/** Clusters (add, pick, remove) and, for the one in use, its integrations and Talos. */
@Composable
fun SettingsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val pairs by app.talos.pairs.collectAsStateWithLifecycle()
  val talosConfigs by app.talos.configs.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  var notice by remember { mutableStateOf<String?>(null) }
  var adding by remember { mutableStateOf(false) }
  var removing by remember { mutableStateOf<StoredCluster?>(null) }
  val imports = rememberConfigImports { notice = it }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.settings_title), null, onBack)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      notice?.let { item { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) } }
      item { Section(stringResource(R.string.settings_clusters)) }
      if (clusters.isEmpty()) item { Text(stringResource(R.string.fleet_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
      items(clusters, key = { it.key }) { c -> ClusterRow(c, c == selected, onSelect = { app.clusters.select(c) }, onRemove = { removing = c }) }
      item { FilledTonalButton(onClick = { adding = true }) { Text(stringResource(R.string.settings_add_cluster)) } }

      selected?.let { cluster ->
        item { Section(cluster.context) }
        item {
          val names = found?.map { it.kind.title }?.distinct().orEmpty()
          NavRow(
            stringResource(R.string.fleet_integrations),
            if (found == null) stringResource(R.string.settings_integrations_looking) else if (names.isEmpty()) stringResource(R.string.settings_integrations_none) else names.joinToString(),
          ) { navigate(IntegrationsKey) }
        }
        val talosFound = found.orEmpty().firstOrNull { it.kind == IntegrationKind.TALOS }
        val paired = talosConfigs.firstOrNull { it.key == pairs[cluster.key] }
        if (talosFound != null || paired != null) {
          item {
            NavRow(
              "Talos",
              paired?.let { stringResource(R.string.fleet_talos_paired, it.context) } ?: stringResource(R.string.settings_talos_unpaired),
              machine = true,
            ) { navigate(TalosKey) }
          }
        }
      }

      item { Section(stringResource(R.string.lock_section)) }
      item { LockSettings() }

      if (app.updates.sideloaded) {
        item { Section(stringResource(R.string.updates_section)) }
        item { UpdatesSettings() }
      }

      item { Section(stringResource(R.string.settings_about)) }
      item {
        val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() }
        Text(stringResource(R.string.settings_about_text, version.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
      }
    }
  }

  if (adding) {
    AddClusterSheet(
      onFile = {
        adding = false
        imports.pickKubeconfig()
      },
      onPaste = {
        adding = false
        imports.paste(null)
      },
      onDismiss = { adding = false },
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
internal fun Section(title: String) {
  Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp))
}

@Composable
private fun ClusterRow(cluster: StoredCluster, isSelected: Boolean, onSelect: () -> Unit, onRemove: () -> Unit) {
  val usable = cluster.problem == null
  Surface(
    onClick = onSelect,
    enabled = usable,
    shape = RoundedCornerShape(20.dp),
    color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
    border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
      RadioButton(selected = isSelected, onClick = onSelect, enabled = usable)
      Column(Modifier.weight(1f)) {
        Text(cluster.context, style = MaterialTheme.typography.titleMedium)
        Text(
          cluster.problem ?: cluster.server.orEmpty(),
          style = MaterialTheme.typography.bodySmall,
          fontFamily = if (usable) Mono else null,
          color = if (usable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
          maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        )
      }
      TextButton(onClick = onRemove) { Text(stringResource(R.string.fleet_remove), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
  }
}

@Composable
internal fun NavRow(title: String, subtitle: String, machine: Boolean = false, onClick: () -> Unit) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(20.dp),
    color = if (machine) LookoutTheme.colors.machineContainer else MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(16.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = if (machine) LookoutTheme.colors.onMachineContainer else MaterialTheme.colorScheme.onSurface)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
    }
  }
}

/** The two ways to add a cluster, as a bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddClusterSheet(onFile: () -> Unit, onPaste: () -> Unit, onDismiss: () -> Unit) {
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(stringResource(R.string.settings_add_cluster), style = MaterialTheme.typography.titleLarge)
      Text(stringResource(R.string.settings_add_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      SheetOption(stringResource(R.string.settings_add_file), stringResource(R.string.settings_add_file_text), onFile)
      SheetOption(stringResource(R.string.settings_add_paste), stringResource(R.string.settings_add_paste_text), onPaste)
    }
  }
}

@Composable
internal fun SheetOption(title: String, subtitle: String, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}
