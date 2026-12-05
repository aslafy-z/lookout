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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.lock.LockSettings
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/** The stored clusters (add, pick, open one) and the settings of the app itself. */
@Composable
fun SettingsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  var notice by remember { mutableStateOf<String?>(null) }
  val imports = rememberConfigImports { notice = it }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.settings_title), null, onBack)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      item { Section(stringResource(R.string.settings_clusters)) }
      if (clusters.isEmpty()) item { Text(stringResource(R.string.fleet_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
      items(clusters, key = { it.key }) { c -> ClusterRow(c, c == selected, onSelect = { app.clusters.select(c) }, onOpen = { navigate(ClusterKey(c.key)) }) }
      item { AddConfigCard(stringResource(R.string.config_add_kube), stringResource(R.string.settings_add_text), onFile = imports.pickKubeconfig, onPaste = { imports.paste(null) }) }
      notice?.let { item { ImportNotice(it) } }

      item { Section(stringResource(R.string.theme_section)) }
      item { ThemeSettings() }

      item { Section(stringResource(R.string.lock_section)) }
      item { LockSettings() }

      if (app.updates.sideloaded) {
        item { Section(stringResource(R.string.updates_section)) }
        item { UpdatesSettings() }
      }

      item { Section(stringResource(R.string.settings_about)) }
      item { NavRow(stringResource(R.string.settings_introduction), stringResource(R.string.settings_replay_onboarding), onClick = app.onboarding::replay) }
      item {
        val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() }
        Text(stringResource(R.string.settings_about_text, version.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
      }
    }
  }
}

@Composable
internal fun Section(title: String) {
  Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp))
}

/**
 * A stored context. The radio puts it in use; with [onOpen] the rest of the row opens its page,
 * behind a chevron, and without it the whole row selects.
 */
@Composable
internal fun ClusterRow(cluster: StoredCluster, isSelected: Boolean, onSelect: () -> Unit, onOpen: (() -> Unit)? = null) {
  val usable = cluster.problem == null
  Surface(
    onClick = onOpen ?: onSelect,
    // A cluster that cannot be used still opens, to be removed.
    enabled = usable || onOpen != null,
    shape = RoundedCornerShape(20.dp),
    color = if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer,
    border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(Modifier.padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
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
      if (onOpen != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** A row that opens something: the chevron tells it from the cards that only show or hold a switch. */
@Composable
internal fun NavRow(title: String, subtitle: String, machine: Boolean = false, onClick: () -> Unit) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(20.dp),
    color = if (machine) LookoutTheme.colors.machineContainer else MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = if (machine) LookoutTheme.colors.onMachineContainer else MaterialTheme.colorScheme.onSurface)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}
