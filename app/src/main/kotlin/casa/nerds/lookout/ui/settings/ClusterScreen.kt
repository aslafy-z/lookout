package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.NodeShellPod
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.cloud.CloudCredentials
import casa.nerds.lookout.cloud.CloudSession
import casa.nerds.lookout.oidc.OidcConfig
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.components.timeLeft
import casa.nerds.lookout.ui.cloud.CloudSignInSheet
import casa.nerds.lookout.ui.cloud.method
import casa.nerds.lookout.ui.cloud.rememberCloudSession
import casa.nerds.lookout.ui.cloud.target
import casa.nerds.lookout.ui.cloud.title
import casa.nerds.lookout.ui.integrations.View
import casa.nerds.lookout.ui.integrations.rememberViews
import casa.nerds.lookout.ui.objects.ConfirmWrite
import casa.nerds.lookout.ui.oidc.SignInSheet
import casa.nerds.lookout.ui.oidc.needsSignIn
import casa.nerds.lookout.ui.oidc.rememberOidcSession
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One stored cluster. In use, it lists its integrations, each opening the view it adds, and
 * Talos; any cluster can be put in use or removed from here.
 */
@Composable
fun ClusterScreen(key: ClusterKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val cluster = clusters.firstOrNull { it.key == key.clusterKey }
  val inUse = cluster != null && cluster == selected
  var removing by remember { mutableStateOf(false) }
  var clearing by remember { mutableStateOf(false) }
  var cleared by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val session = rememberOidcSession(cluster)
  val signIn = session?.status?.collectAsStateWithLifecycle()?.value
  var signingIn by rememberSaveable { mutableStateOf(false) }
  val cloud = rememberCloudSession(cluster)
  val cloudStatus = cloud?.status?.collectAsStateWithLifecycle()?.value
  var cloudSigningIn by rememberSaveable { mutableStateOf(false) }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(cluster?.context ?: key.clusterKey.substringAfter('/'), if (inUse) stringResource(R.string.cluster_in_use, cluster?.server.orEmpty()) else cluster?.server, onBack, titleIsData = true, subtitleIsData = true)
    if (cluster == null) {
      Text(stringResource(R.string.cluster_gone), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
      return@Column
    }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      cluster.problem?.let { item { Selectable(Modifier.padding(horizontal = 4.dp)) { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } } }
      if (cluster.execPlugin) item { PhoneIdentityLink() }
      if (cluster.tlsServerName != null || cluster.proxy != null) item { ConnectionFacts(cluster) }
      if (session != null && signIn != null) item { SignInFacts(session.config, signIn) }
      if (cloud != null && cloudStatus != null) item { CloudFacts(cloud, cloudStatus) }
      if (inUse) {
        item { AccessSection(app, cluster) }
        item {
          val versions = clusterVersions()
          if (versions.isNotEmpty()) {
            Column {
              Section(stringResource(R.string.about_versions))
              VersionRows(versions)
            }
          }
        }
        item { Section(stringResource(R.string.fleet_integrations)) }
        item {
          Column {
            IntegrationList(app, navigate)
            Hairline()
            TalosRow(app) { navigate(TalosKey) }
          }
        }
      } else {
        item { Text(stringResource(R.string.cluster_not_in_use), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
      }
      item { Box(Modifier.padding(top = 16.dp)) { Section(stringResource(R.string.cluster_safety)) } }
      item { ReadOnlyRow(app, cluster.key) }
      if (inUse) item { NodeShellPods(app, cluster) }
    }
    val needsSignIn = signIn?.needsSignIn() == true || cloudStatus?.needsSignIn() == true
    ActionBar(
      listOfNotNull(
        if (inUse) PageAction(stringResource(R.string.integrations_rescan), ActionRole.READ) { scope.launch { runCatching { app.currentData()?.call(Priority.USER) { app.integrations.discover(it) } } } }
        else PageAction(stringResource(R.string.cluster_use), ActionRole.CHANGE, primary = true, enabled = cluster.problem == null) { app.clusters.select(cluster) },
        // What the page is opened for while the cluster in use waits for a sign-in.
        signIn?.let { PageAction(stringResource(if (it == OidcStatus.SignedOut) R.string.oidc_sign_in else R.string.oidc_sign_in_again), ActionRole.CHANGE, primary = inUse && needsSignIn) { signingIn = true } },
        signIn?.let { PageAction(stringResource(R.string.oidc_sign_out), ActionRole.DESTRUCTIVE, enabled = it != OidcStatus.SignedOut) { scope.launch { withContext(Dispatchers.IO) { session?.signOut() } } } },
        cloudStatus?.let { PageAction(stringResource(if (it == OidcStatus.SignedOut) R.string.oidc_sign_in else R.string.oidc_sign_in_again), ActionRole.CHANGE, primary = inUse && needsSignIn) { cloudSigningIn = true } },
        // Deletes the stored credentials, not only the token.
        cloudStatus?.let { PageAction(stringResource(R.string.oidc_sign_out), ActionRole.DESTRUCTIVE, enabled = it != OidcStatus.SignedOut) { scope.launch { withContext(Dispatchers.IO) { cloud?.signOut() } } } },
        PageAction(stringResource(R.string.cluster_clear_cache), ActionRole.CHANGE) { clearing = true },
        PageAction(stringResource(R.string.cluster_remove), ActionRole.DESTRUCTIVE) { removing = true },
      ),
      notice = if (cleared) stringResource(R.string.cluster_cache_cleared) else null,
    )
  }
  if (signingIn && cluster != null) SignInSheet(cluster) { signingIn = false }
  if (cloudSigningIn && cluster != null) CloudSignInSheet(cluster) { cloudSigningIn = false }

  if (clearing && cluster != null) {
    AlertDialog(
      onDismissRequest = { clearing = false },
      title = { Text(stringResource(R.string.cluster_clear_cache_title, cluster.context)) },
      text = { Text(stringResource(R.string.cluster_clear_cache_text)) },
      confirmButton = {
        TextButton(
          onClick = {
            clearing = false
            scope.launch {
              app.clearCache(cluster)
              cleared = true
            }
          }
        ) {
          Text(stringResource(R.string.cluster_clear_cache))
        }
      },
      dismissButton = { TextButton(onClick = { clearing = false }) { Text(stringResource(R.string.write_cancel)) } },
    )
  }

  if (removing && cluster != null) {
    val sameFile = clusters.filter { it.fileId == cluster.fileId }.map { it.context }
    AlertDialog(
      onDismissRequest = { removing = false },
      title = { Text(stringResource(R.string.fleet_remove_title, cluster.context)) },
      text = { Text(pluralStringResource(R.plurals.fleet_remove_text, sameFile.size, sameFile.size, sameFile.joinToString())) },
      confirmButton = {
        TextButton(onClick = {
          removing = false
          // On the application's scope: this screen closes before the files are gone.
          app.appScope.launch { app.removeKubeconfig(cluster.fileId) }
          onBack()
        }) { Text(stringResource(R.string.fleet_remove), color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.write_cancel)) } },
    )
  }
}

/**
 * What discovery found, Talos aside. A row whose integration adds a view opens it; a switch
 * shows where turning it off changes the app.
 */
@Composable
private fun IntegrationList(app: LookoutApplication, navigate: (NavKey) -> Unit) {
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val disabled by app.integrations.disabled.collectAsStateWithLifecycle()
  val problem by app.integrations.problem.collectAsStateWithLifecycle()
  val views = rememberViews()
  val list = found?.filter { it.kind != IntegrationKind.TALOS }
  Column {
    problem?.let { Text(stringResource(R.string.integrations_problem, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp)) }
    when {
      list == null -> if (problem == null) Text(stringResource(R.string.settings_integrations_looking), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
      list.isEmpty() -> Text(stringResource(R.string.integrations_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
      else -> {
        FlatRows(list) { integration ->
          IntegrationRow(integration, enabled = integration.id !in disabled, view = views.firstOrNull { it.kind == integration.kind }, onOpen = navigate) { app.integrations.setEnabled(integration, it) }
          if (integration.kind == IntegrationKind.MIMIR) MimirTenantRow(app)
        }
      }
    }
  }
}

/** [view] is the screen the integration adds while it is on: the row opens it, behind a chevron. */
@Composable
private fun IntegrationRow(integration: Integration, enabled: Boolean, view: View?, onOpen: (NavKey) -> Unit, onToggle: (Boolean) -> Unit) {
  val open = view?.let { Modifier.clip(Corners.inset).clickable(onClickLabel = stringResource(R.string.cluster_integration_open, it.title.text())) { onOpen(it.key) } } ?: Modifier
  Row(Modifier.fillMaxWidth().then(open).heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Column(Modifier.weight(1f)) {
      Text(integration.kind.title, style = MaterialTheme.typography.titleSmall)
      // Cut in the middle so the port stays; selectable where the row opens nothing.
      Selectable(enabled = view == null) {
        Text(integration.service?.toString() ?: integration.detail.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
      }
    }
    // Before the switch, so the switches of every row stay in one column.
    if (view != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    // What cannot be read adds nothing to turn off.
    if (integration.kind.switchable && !integration.unread) Switch(checked = enabled, onCheckedChange = onToggle)
  }
}

/** What the kubeconfig sets about the way to the API server: the name asked of it, and the proxy. A proxy password is masked. */
@Composable
private fun ConnectionFacts(cluster: StoredCluster) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Section(stringResource(R.string.cluster_connection))
    FlatRows(
      listOfNotNull(
        cluster.tlsServerName?.let { FactRow(stringResource(if (cluster.skipsTlsVerify) R.string.cluster_tls_server_name_unchecked else R.string.cluster_tls_server_name), it, mono = true) },
        cluster.proxy?.let { FactRow(stringResource(R.string.cluster_proxy), it, mono = true) },
      )
    ) {
      Fact(it)
    }
  }
}

/** How the cluster signs people in, and who is signed in until when. Tokens are never shown. */
@Composable
private fun SignInFacts(config: OidcConfig, status: OidcStatus) {
  val now by produceState(System.currentTimeMillis() / 1000, status) {
    while (true) {
      value = System.currentTimeMillis() / 1000
      delay(1_000)
    }
  }
  val who = (status as? OidcStatus.SignedIn)?.who ?: (status as? OidcStatus.Lapsed)?.who
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Section(stringResource(R.string.oidc_section))
    val state =
      when {
        status == OidcStatus.SignedOut -> FactRow(stringResource(R.string.oidc_state), stringResource(R.string.oidc_state_signed_out))
        status.needsSignIn(now) -> FactRow(stringResource(R.string.oidc_state), if (who != null) stringResource(R.string.oidc_state_lapsed, who) else stringResource(R.string.oidc_state_lapsed_unknown))
        else -> FactRow(stringResource(R.string.oidc_signed_in_as), who ?: stringResource(R.string.oidc_who_unknown), mono = who != null)
      }
    val expires =
      if (status is OidcStatus.SignedIn && !status.needsSignIn(now)) {
        val left = status.expiresAt?.let { it - now }
        FactRow(
          stringResource(R.string.oidc_expires),
          when {
            left == null -> stringResource(R.string.oidc_expires_unknown)
            left <= 0 -> stringResource(R.string.oidc_expires_renewing)
            status.renews -> stringResource(R.string.oidc_expires_renews, timeLeft(left))
            else -> stringResource(R.string.oidc_expires_ends, timeLeft(left))
          },
        )
      } else null
    FlatRows(listOfNotNull(FactRow(stringResource(R.string.oidc_issuer), config.issuer, mono = true), FactRow(stringResource(R.string.oidc_client), config.clientId, mono = true), state, expires)) { Fact(it) }
  }
}

/**
 * The cloud the cluster signs in at in place of its exec plugin: which cluster there, the kind
 * of credentials kept (never their values), who they are, and when the token is made again.
 */
@Composable
private fun CloudFacts(session: CloudSession, status: OidcStatus) {
  val now by produceState(System.currentTimeMillis() / 1000, status) {
    while (true) {
      value = System.currentTimeMillis() / 1000
      delay(1_000)
    }
  }
  val credentials = session.method
  val who = (status as? OidcStatus.SignedIn)?.who ?: (status as? OidcStatus.Lapsed)?.who
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Section(stringResource(R.string.oidc_section))
    val token =
      when (status) {
        OidcStatus.SignedOut -> FactRow(stringResource(R.string.oidc_state), stringResource(R.string.cloud_state_none))
        is OidcStatus.Lapsed -> FactRow(stringResource(R.string.oidc_state), stringResource(R.string.cloud_state_refused))
        is OidcStatus.SignedIn -> {
          val left = status.expiresAt?.let { it - now }
          FactRow(
            stringResource(R.string.cloud_token),
            when {
              status.expiresAt == null && credentials is CloudCredentials.Rancher -> stringResource(R.string.cloud_token_no_expiry)
              left == null -> stringResource(R.string.cloud_token_next_read)
              left <= CloudSession.MARGIN_SECONDS -> stringResource(R.string.oidc_expires_renewing)
              else -> stringResource(R.string.oidc_expires_renews, timeLeft(left))
            },
          )
        }
      }
    FlatRows(
      listOfNotNull(
        FactRow(stringResource(R.string.cloud_provider), session.plugin.provider.title()),
        session.plugin.target()?.let { FactRow(stringResource(R.string.cloud_cluster), it, mono = true) },
        credentials?.let { FactRow(stringResource(R.string.cloud_credentials), it.method()) },
        who?.let { FactRow(stringResource(R.string.oidc_signed_in_as), it, mono = true) },
        token,
      )
    ) {
      Fact(it)
    }
  }
}

/** One fact of a cluster: its label, and the value to read and copy. */
private data class FactRow(val label: String, val value: String, val mono: Boolean = false)

@Composable
private fun Fact(row: FactRow) {
  Row(Modifier.heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(row.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Selectable { Text(row.value, fontFamily = if (row.mono) Mono else null, style = MaterialTheme.typography.bodyMedium) }
    }
    CopyButton(row.label) { row.value }
  }
}

/** Blocks every change Lookout can make to this cluster, the shell included. */
@Composable
private fun ReadOnlyRow(app: LookoutApplication, clusterKey: String) {
  val readOnly by app.clusters.readOnly.collectAsStateWithLifecycle()
  ReadOnlySwitchRow(clusterKey in readOnly) { app.clusters.setReadOnly(clusterKey, it) }
}

/** The whole row is the switch, so a tap on its title or its line turns it too. */
@Composable
internal fun ReadOnlySwitchRow(on: Boolean, onChange: (Boolean) -> Unit) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(Corners.inset).toggleable(value = on, role = Role.Switch, onValueChange = onChange).padding(horizontal = 4.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.cluster_read_only), style = MaterialTheme.typography.titleSmall)
      Text(stringResource(R.string.cluster_read_only_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Switch(checked = on, onCheckedChange = null)
  }
}

/**
 * The node shell pods Lookout created on this cluster and that are still there: each is a
 * privileged pod, so each is shown until it is gone, with Delete on its row.
 */
@Composable
private fun NodeShellPods(app: LookoutApplication, cluster: StoredCluster) {
  val data = remember(cluster.key) { app.data(cluster) }
  val pods by produceState(Loaded<List<NodeShellPod>>(), cluster.key) { data.nodeShellPods().state.collect { value = it } }
  val readOnly by app.clusters.readOnly.collectAsStateWithLifecycle()
  var deleting by remember { mutableStateOf<NodeShellPod?>(null) }
  val scope = rememberCoroutineScope()
  val list = pods.value.orEmpty()
  // A cluster that refuses the list is told only when nothing was read before: most clusters have no such pod.
  val failed = pods.error?.takeIf { pods.value == null && it.isNotEmpty() }
  if (list.isEmpty() && failed == null) return
  Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Section(stringResource(R.string.cluster_node_shells, list.size))
    failed?.let { Text(stringResource(R.string.cluster_node_shells_failed, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
    if (list.isNotEmpty()) Text(stringResource(R.string.cluster_node_shells_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
    FlatRows(list) { pod ->
      Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Selectable(Modifier.weight(1f)) {
          Column {
            Text(pod.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
            Text(listOfNotNull(pod.namespace, pod.node, pod.phase, pod.created).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        CopyButton(pod.name) { "${pod.namespace}/${pod.name}" }
        TextButton(onClick = { deleting = pod }, enabled = cluster.key !in readOnly, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.write_delete), color = if (cluster.key in readOnly) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error) }
      }
    }
  }
  deleting?.let { pod ->
    ConfirmWrite(WriteAction.DeleteNodeShell(pod.namespace, pod.name), cluster.context, null, data::write) { done ->
      deleting = null
      if (done != null) scope.launch { runCatching { data.refresh(data.nodeShellPods()) } }
    }
  }
}

@Composable
private fun TalosRow(app: LookoutApplication, onClick: () -> Unit) {
  val cluster by app.clusters.selected.collectAsStateWithLifecycle()
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val pairs by app.talos.pairs.collectAsStateWithLifecycle()
  val configs by app.talos.configs.collectAsStateWithLifecycle()
  val paired = configs.firstOrNull { it.key == pairs[cluster?.key] }
  NavRow(
    "Talos",
    when {
      paired != null -> stringResource(R.string.fleet_talos_paired, paired.context)
      found.orEmpty().any { it.kind == IntegrationKind.TALOS } -> stringResource(R.string.settings_talos_unpaired)
      found == null -> stringResource(R.string.settings_integrations_looking)
      else -> stringResource(R.string.talos_not_detected)
    },
    machine = true,
    onClick = onClick,
  )
}
