package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.ui.components.SectionTitle
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.ui.lock.LockSettings
import casa.nerds.lookout.ui.oidc.needsSignIn
import casa.nerds.lookout.ui.oidc.rememberOidcStatus
import casa.nerds.lookout.ui.theme.Corners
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
      item {
        // The rows of a section share the page: a hairline between two, no card around any.
        Column {
          FlatRows(clusters) { c -> ClusterRow(c) { navigate(ClusterKey(c.key)) } }
          if (clusters.isNotEmpty()) Hairline()
          AddConfigRow(stringResource(R.string.config_add_kube), stringResource(R.string.settings_add_text), onFile = imports.pickKubeconfig, onPaste = { imports.paste(null) }, onScan = { imports.scan(null) }, primary = clusters.isEmpty())
        }
      }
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

/** A section title of the Settings pages, on the 4 dp their rows keep for a pressed shape. */
@Composable
internal fun Section(title: String) {
  SectionTitle(title, Modifier.padding(horizontal = 4.dp))
}

/**
 * A stored context, which opens its page: the place to put it in use, sign in, or remove it.
 * Which one is in use is for the pill of Now to tell.
 */
@Composable
private fun ClusterRow(cluster: StoredCluster, onOpen: () -> Unit) {
  val usable = cluster.problem == null
  val signedOut = rememberOidcStatus(cluster)?.needsSignIn() == true
  Row(Modifier.fillMaxWidth().clip(Corners.inset).clickable(onClick = onOpen).heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(cluster.context, style = MaterialTheme.typography.titleMedium)
      Text(
        cluster.problem ?: if (signedOut) stringResource(R.string.oidc_row_sign_in, cluster.server.orEmpty()) else cluster.server.orEmpty(),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = if (usable) Mono else null,
        color = if (usable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        // A problem says what to do about it after why: it gets room for both.
        maxLines = if (usable) 1 else 3, softWrap = !usable, overflow = TextOverflow.Ellipsis,
      )
    }
    Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** A cluster to put in use: its name and server, the one in use marked. One that cannot be read says why and cannot be picked. */
@Composable
internal fun ClusterPickRow(cluster: StoredCluster, isSelected: Boolean, onSelect: () -> Unit) {
  val usable = cluster.problem == null
  Row(
    Modifier.fillMaxWidth().clip(Corners.inset).selectable(selected = isSelected, enabled = usable, role = Role.RadioButton, onClick = onSelect).heightIn(min = 56.dp).padding(end = 8.dp),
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
        // A problem says what to do about it after why: it gets room for both.
        maxLines = if (usable) 1 else 3, softWrap = !usable, overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

/** The guide's recipe for a read-only identity of the phone's own, with its token in the kubeconfig. */
private const val PHONE_IDENTITY_GUIDE = About.REPOSITORY + "/blob/main/docs/reaching-a-cluster.md#an-identity-for-the-phone"

/** Opens [PHONE_IDENTITY_GUIDE] in the browser, for a cluster whose user runs an exec plugin a phone cannot run. */
@Composable
internal fun PhoneIdentityLink(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  TextButton(onClick = { openBrowser(context, PHONE_IDENTITY_GUIDE) }, modifier = modifier) { Text(stringResource(R.string.cluster_phone_identity)) }
}

/** A row that opens something, behind a chevron: flat on its page, with a [Hairline] between two of them. */
@Composable
internal fun NavRow(title: String, subtitle: String, machine: Boolean = false, onClick: () -> Unit) {
  Row(
    Modifier.fillMaxWidth().clip(Corners.inset).clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = if (machine) LookoutTheme.colors.onMachineContainer else MaterialTheme.colorScheme.onSurface)
      if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}
