package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import casa.nerds.lookout.ui.oidc.needsSignIn
import casa.nerds.lookout.ui.oidc.rememberOidcStatus
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/** The stored clusters (add one, open the page of one) and the settings of the app itself. */
@Composable
fun SettingsScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  var notice by remember { mutableStateOf<String?>(null) }
  val imports = rememberConfigImports { notice = it }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.settings_title), null, onBack)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      item { Section(stringResource(R.string.settings_clusters)) }
      if (clusters.isEmpty()) item { Text(stringResource(R.string.fleet_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
      items(clusters, key = { it.key }) { c -> ClusterRow(c) { navigate(ClusterKey(c.key)) } }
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

      about(navigate)
    }
  }
}

@Composable
internal fun Section(title: String) {
  Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 16.dp, bottom = 4.dp))
}

/**
 * A stored context, which opens its page: the place to put it in use, sign in, or remove it.
 * Which one is in use is for the pill of Now to tell.
 */
@Composable
private fun ClusterRow(cluster: StoredCluster, onOpen: () -> Unit) {
  val usable = cluster.problem == null
  val signedOut = rememberOidcStatus(cluster)?.needsSignIn() == true
  Surface(onClick = onOpen, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(cluster.context, style = MaterialTheme.typography.titleMedium)
        Text(
          cluster.problem ?: if (signedOut) stringResource(R.string.oidc_row_sign_in, cluster.server.orEmpty()) else cluster.server.orEmpty(),
          style = MaterialTheme.typography.bodySmall,
          fontFamily = if (usable) Mono else null,
          color = if (usable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
          maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        )
      }
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** A cluster to put in use: its name and server, the one in use marked. One that cannot be read says why and cannot be picked. */
@Composable
internal fun ClusterPickRow(cluster: StoredCluster, isSelected: Boolean, onSelect: () -> Unit) {
  val usable = cluster.problem == null
  Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).selectable(selected = isSelected, enabled = usable, role = Role.RadioButton, onClick = onSelect).heightIn(min = 56.dp).padding(end = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    RadioButton(selected = isSelected, onClick = null, enabled = usable, modifier = Modifier.padding(horizontal = 12.dp))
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
