package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.CertificateEnd
import casa.nerds.lookout.kube.ClusterWatch
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.deviceFixes
import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.components.tone
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.Reading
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import casa.nerds.lookout.ui.components.PaneDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.ui.components.Caution
import casa.nerds.lookout.ui.components.CertificateLine
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.text.few
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.ui.components.readableWidth
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.RescanSummary
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.kube.NodeShellPod
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.oidc.OidcConfig
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.store.StoredTalos
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.components.DemoTag
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ClusterColorRow
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.components.timeLeft
import casa.nerds.lookout.ui.cloud.CloudSignInSheet
import casa.nerds.lookout.ui.cloud.CloudSignInCard
import casa.nerds.lookout.ui.cloud.CloudSignedInRows
import casa.nerds.lookout.ui.cloud.rememberCloudSession
import casa.nerds.lookout.ui.integrations.View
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
 * Talos on a Talos cluster; any cluster can be put in use or removed from here.
 */
@Composable
fun ClusterScreen(key: ClusterKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val cluster = clusters.firstOrNull { it.key == key.clusterKey }
  val inUse = cluster != null && cluster == selected
  val known by app.integrations.known.collectAsStateWithLifecycle()
  val integrations = remember(key.clusterKey, selected?.key, known) { ClusterIntegrations.of(key.clusterKey, selected?.key, known) }
  var removing by remember { mutableStateOf(false) }
  var clearing by remember { mutableStateOf(false) }
  var cleared by remember { mutableStateOf(false) }
  var rescanning by remember { mutableStateOf(false) }
  // What the last rescan changed, and whether it failed.
  var rescanned by remember { mutableStateOf<Pair<Txt, Boolean>?>(null) }
  val scope = rememberCoroutineScope()
  val session = rememberOidcSession(cluster)
  val signIn = session?.status?.collectAsStateWithLifecycle()?.value
  var signingIn by rememberSaveable { mutableStateOf(false) }
  val cloud = rememberCloudSession(cluster)
  val cloudStatus = cloud?.status?.collectAsStateWithLifecycle()?.value
  var cloudSigningIn by rememberSaveable { mutableStateOf(false) }
  var renaming by rememberSaveable { mutableStateOf(false) }
  var moving by rememberSaveable { mutableStateOf(false) }
  val name = cluster?.let { clusterName(it) }
  var importNotice by remember { mutableStateOf<String?>(null) }
  val imports = rememberConfigImports { importNotice = it }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val where = if (cluster?.demo == true) stringResource(R.string.demo_where) else cluster?.server
    // A renamed cluster keeps its context name in sight: it is the one kubectl and the kubeconfig know.
    val renamed = cluster?.context?.takeIf { it != name }
    ScreenHeader(name ?: key.clusterKey.substringAfter('/'), if (inUse) stringResource(R.string.cluster_in_use, where.orEmpty()) else where, onBack, titleIsData = true, subtitleIsData = cluster?.demo != true, secondary = renamed?.let { stringResource(R.string.cluster_context_name, it) }) {
      if (cluster?.demo == true) DemoTag(Modifier.padding(end = 8.dp))
    }
    if (cluster == null) {
      Text(stringResource(R.string.cluster_gone), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
      return@Column
    }
    val now = System.currentTimeMillis() / 1000
    // Talos is told by the nodes, by nodes that cannot be read, or by a pairing: nothing shows while
    // discovery has not answered.
    val talos = talosPaired(app, cluster.key) != null || integrations.mayRunTalos
    val parts = ClusterParts.of(cluster.cloud, cluster.oidcIssuer != null, if (cluster.cloud != null) cloudStatus else signIn, inUse, now, talos = talos, demo = cluster.demo)
    val signedOut = ClusterParts.signedOut(cluster.cloud, if (cluster.cloud != null) cloudStatus else signIn, now)
    // Deletes the stored credentials, not only the token.
    val cloudSignOut: () -> Unit = { scope.launch { withContext(Dispatchers.IO) { cloud?.signOut() } } }
    // Why the cluster in use cannot be read, when it is the way or the credentials: told once, under Connection.
    // That nobody is signed in has a card or a row of its own on this page.
    val connection = (connectionFailure(app, cluster, inUse) ?: integrationsProblem(integrations)?.takeIf { it.kind.connection })?.takeUnless { signedOut && it.kind == FailureKind.SIGN_IN }
    val newConfig = if (cluster.demo) NewConfig.NO else ClusterParts.newConfig(cluster.problem != null, connection?.kind, cluster.ends, now)
    LazyColumn(Modifier.weight(1f).readableWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      when (val status = ContextStatus.of(cluster, null, now)) {
        is ContextStatus.UnknownPlugin -> item { UnknownPluginNote(status) }
        is ContextStatus.Broken -> item { BrokenNote(status) }
        else -> Unit
      }
      item { ConnectionFacts(cluster, connection, serverTroubles(app, cluster, inUse), now) }
      if (newConfig != NewConfig.NO)
        item {
          Column {
            Section(stringResource(R.string.cluster_new_config))
            Text(stringResource(R.string.cluster_new_config_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
            // A cluster not in use has Use as the action of its page.
            AddConfigButtons(onFile = { imports.pick(cluster.key) }, onPaste = { imports.paste(cluster.key) }, onScan = { imports.scan(cluster.key) }, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp), primary = inUse && newConfig == NewConfig.NOW)
            importNotice?.let { ImportNotice(it) }
          }
        }
      for (part in parts) {
        when (part) {
          ClusterPart.SIGN_IN_CARD -> item { CloudSignInCard(cluster) }
          ClusterPart.SIGN_IN_ROW -> (cloudStatus as? OidcStatus.SignedIn)?.let { status -> cloud.let { item { CloudSignedInRows(it, status, onSignIn = { cloudSigningIn = true }, onSignOut = cloudSignOut) } } }
          ClusterPart.OIDC_FACTS -> if (session != null && signIn != null) item { SignInFacts(session.config, signIn) }
          ClusterPart.ACT_AS -> item { ActAsSection(app, cluster) }
          ClusterPart.ACCESS -> item { AccessSection(app, cluster) }
          ClusterPart.VERSIONS ->
            item {
              // Larger than a phone a version still read keeps its row: the page under it does not move when it comes.
              val versions = if (LocalPane.current.large) clusterVersionRows() else clusterVersions()
              if (versions.isNotEmpty()) {
                Column {
                  Section(stringResource(R.string.about_versions))
                  VersionRows(versions)
                }
              }
            }
          ClusterPart.INTEGRATIONS -> {
            item { Section(stringResource(R.string.fleet_integrations)) }
            item { IntegrationList(app, cluster, integrations, notRead = connection != null, navigate) }
          }
          ClusterPart.MACHINES ->
            item {
              Column {
                Section(stringResource(R.string.cluster_machines))
                PoolLabelRow(app, cluster)
                MachinesLayoutRow(app, cluster)
              }
            }
          ClusterPart.TALOS ->
            item {
              Column {
                Section(stringResource(R.string.talos_title))
                TalosRow(app, key.clusterKey) { navigate(TalosKey) }
              }
            }
          ClusterPart.NOT_IN_USE -> item { Text(stringResource(R.string.cluster_not_in_use), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
          ClusterPart.SAFETY -> {
            item { Box(Modifier.padding(top = 16.dp)) { Section(stringResource(R.string.cluster_safety)) } }
            item { ClusterColorRow(cluster.key) }
            item { ReadOnlyRow(app, cluster.key) }
          }
          ClusterPart.NODE_SHELLS -> item { NodeShellPods(app, cluster) }
        }
      }
    }
    val needsSignIn = signIn?.needsSignIn() == true
    ActionBar(
      listOfNotNull(
        // Signed out, nothing is read: the card says so and Rescan is the first to go in the menu.
        if (inUse)
          PageAction(stringResource(R.string.integrations_rescan), ActionRole.READ, menu = signedOut, busy = rescanning) {
            rescanning = true
            rescanned = null
            cleared = false
            scope.launch {
              val before = app.integrations.known.value.takeIf { it.cluster == cluster.key }?.found
              val result = runCatching { app.currentData()?.discover(Priority.USER) }
              val failure = result.exceptionOrNull()?.let(app::failure) ?: app.integrations.problem.value
              rescanned = RescanSummary.of(before, result.getOrNull() ?: before.orEmpty(), failure) to (failure != null)
              rescanning = false
            }
          }
        else PageAction(stringResource(R.string.cluster_use), ActionRole.CHANGE, primary = true, enabled = cluster.problem == null) { app.clusters.select(cluster) },
        // What the page is opened for while the cluster in use waits for a sign-in.
        signIn?.let { PageAction(stringResource(if (it == OidcStatus.SignedOut) R.string.oidc_sign_in else R.string.oidc_sign_in_again), ActionRole.CHANGE, primary = inUse && needsSignIn) { signingIn = true } },
        signIn?.let { PageAction(stringResource(R.string.oidc_sign_out), ActionRole.DESTRUCTIVE, enabled = it != OidcStatus.SignedOut) { scope.launch { withContext(Dispatchers.IO) { session.signOut() } } } },
        // Refused credentials stay stored until replaced or deleted: the card signs in again, this deletes them.
        (cloudStatus as? OidcStatus.Lapsed)?.let { PageAction(stringResource(R.string.oidc_sign_out), ActionRole.DESTRUCTIVE, menu = true, onClick = cloudSignOut) },
        PageAction(stringResource(R.string.cluster_clear_cache), ActionRole.CHANGE) { clearing = true },
        PageAction(stringResource(R.string.cluster_rename), ActionRole.CHANGE, menu = true) { renaming = true },
        // In sight when the address leads nowhere from here.
        if (cluster.server != null && !cluster.demo) PageAction(stringResource(R.string.cluster_address_change), ActionRole.CHANGE, menu = !cluster.here) { moving = true } else null,
        // The demo has no kubeconfig to remove: only itself.
        PageAction(stringResource(if (cluster.demo) R.string.fleet_remove else R.string.cluster_remove), ActionRole.DESTRUCTIVE) { removing = true },
      ),
      notice =
        if (cleared) ActionNotices.done(txt(R.string.cluster_cache_cleared))
        else rescanned?.let { (summary, failed) -> if (failed) ActionNotices.failed(summary) else ActionNotices.done(summary) },
    )
  }
  if (signingIn && cluster != null) SignInSheet(cluster) { signingIn = false }
  if (cloudSigningIn && cluster != null) CloudSignInSheet(cluster) { cloudSigningIn = false }

  if (clearing && cluster != null) {
    PaneDialog(
      onDismissRequest = { clearing = false },
      title = { Text(stringResource(R.string.cluster_clear_cache_title, name.orEmpty())) },
      text = { Text(stringResource(if (talosPaired(app, cluster.key) != null) R.string.cluster_clear_cache_text_talos else R.string.cluster_clear_cache_text)) },
      confirmButton = {
        TextButton(
          onClick = {
            clearing = false
            scope.launch {
              app.clearCache(cluster)
              rescanned = null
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

  if (renaming && cluster != null) RenameDialog(cluster, name.orEmpty(), onRename = { app.clusters.setName(cluster.key, it) }) { renaming = false }

  if (moving && cluster != null) AddressDialog(app, cluster) { moving = false }

  if (removing && cluster != null) {
    val sameFile = clusters.filter { it.fileId == cluster.fileId }.map { it.context }
    PaneDialog(
      onDismissRequest = { removing = false },
      title = { Text(stringResource(R.string.fleet_remove_title, name.orEmpty())) },
      text = { Text(if (cluster.demo) stringResource(R.string.demo_remove_text) else pluralStringResource(R.plurals.fleet_remove_text, sameFile.size, sameFile.size, sameFile.joinToString())) },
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
 * Gives [cluster] a name of its own, kept on the phone: the kubeconfig is not changed. The field
 * opens on [name], the name in use; emptied, or set back with its button, the context name shows
 * again.
 */
@Composable
private fun RenameDialog(cluster: StoredCluster, name: String, onRename: (String?) -> Unit, onDismiss: () -> Unit) {
  // Selected whole, so typing replaces it.
  var text by rememberSaveable(cluster.key, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
  val focus = remember { FocusRequester() }
  val save = {
    onRename(text.text)
    onDismiss()
  }
  PaneDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.cluster_rename_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.cluster_rename_text, cluster.context), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(
          value = text,
          onValueChange = { text = it },
          label = { Text(stringResource(R.string.cluster_rename_name)) },
          placeholder = { Text(cluster.context) },
          singleLine = true,
          trailingIcon = {
            if (text.text.isNotEmpty()) IconButton(onClick = { text = TextFieldValue() }) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.filter_clear)) }
          },
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
          keyboardActions = KeyboardActions(onDone = { save() }),
          modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        TextButton(onClick = { text = TextFieldValue(cluster.context, TextRange(cluster.context.length)) }, enabled = text.text != cluster.context, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cluster_rename_reset)) }
      }
    },
    confirmButton = { TextButton(onClick = save) { Text(stringResource(R.string.cluster_rename)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.write_cancel)) } },
  )
  LaunchedEffect(Unit) { focus.requestFocus() }
}

/**
 * What discovery found in the [cluster] of the page, Talos aside. A row whose integration adds a
 * view opens it; a switch shows where turning it off changes the app. Except in the demo, a
 * person may name a service that was not found; credentials held to some namespaces are told
 * where the Services were looked for.
 */
@Composable
private fun IntegrationList(app: LookoutApplication, cluster: StoredCluster, integrations: ClusterIntegrations, notRead: Boolean, navigate: (NavKey) -> Unit) {
  val gives = !cluster.demo
  // Read from what is known: a store of another namespace is not one the cluster lacks.
  val access = remember(cluster.key) { app.data(cluster) }.access.last.collectAsStateWithLifecycle().value.value
  // A failure of the way or the credentials is Connection's to tell: here what was found before stays, or "Not read".
  val problem = integrationsProblem(integrations)?.takeIf { !notRead && !it.kind.connection }
  Column {
    problem?.let { ReadFailed(stringResource(R.string.integrations_problem, it.said.text()), Modifier.padding(horizontal = 4.dp), it.kind.tone()) }
    when {
      integrations !is ClusterIntegrations.Found && notRead -> Text(stringResource(R.string.cluster_not_read), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
      integrations !is ClusterIntegrations.Found -> if (problem == null) Reading(stringResource(R.string.settings_integrations_looking), Modifier.padding(horizontal = 4.dp), MaterialTheme.typography.bodyMedium)
      integrations.rows.isEmpty() -> EmptyNote(stringResource(R.string.integrations_none))
      else -> {
        FlatRows(integrations.rows) { row ->
          IntegrationRow(row.integration, enabled = row.enabled, view = row.view, onOpen = navigate) {
            app.integrations.setEnabled(row.integration, it)
            if (app.integrations.storeUnasked()) app.discoverAgain()
          }
          TenantRow(app, row.integration.kind)
          StoreClusterRow(app, row.integration)
          row.integration.given?.let { GivenRow(it, app.integrations::takeBack) }
        }
      }
    }
    (integrations as? ClusterIntegrations.Found)?.gap?.let { MetricsGapRows(app, it, gives) }
    if (integrations is ClusterIntegrations.Found && gives) {
      access?.namespaces?.takeIf { it.isNotEmpty() && Listed.SERVICES in access.refused }?.let {
        Text(stringResource(R.string.integrations_looked_in, few(it, 3)), Modifier.padding(horizontal = 4.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      GiveServiceRow(app)
    }
  }
}

/** [view] is the screen the integration adds while it is on: the row opens it, behind a chevron. */
@Composable
private fun IntegrationRow(integration: Integration, enabled: Boolean, view: View?, onOpen: (NavKey) -> Unit, onToggle: (Boolean) -> Unit) {
  val open = view?.let { { onOpen(it.key) } }
  val openLabel = view?.let { stringResource(R.string.cluster_integration_open, it.title.text()) }
  // Cut in the middle so the port stays; selectable where the row opens nothing.
  val detail: @Composable () -> Unit = {
    Selectable(enabled = view == null) {
      Text(integration.given?.address ?: integration.service?.toString() ?: integration.detail.text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    }
  }
  // What cannot be read adds nothing to turn off.
  if (integration.kind.switchable && !integration.unread) {
    SwitchRow(integration.kind.title, enabled, onToggle, titleStyle = MaterialTheme.typography.titleSmall, onOpen = open, openLabel = openLabel, supportingContent = detail)
    return
  }
  val target = open?.let { Modifier.clip(Corners.inset).clickable(onClickLabel = openLabel, onClick = it) } ?: Modifier
  Row(Modifier.fillMaxWidth().then(target).heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Column(Modifier.weight(1f)) {
      Text(integration.kind.title, style = MaterialTheme.typography.titleSmall)
      detail()
    }
    if (view != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
  }
}

/** Why discovery last failed for the cluster of the page. */
private fun integrationsProblem(integrations: ClusterIntegrations): ReadFailure? = (integrations as? ClusterIntegrations.Looking)?.problem ?: (integrations as? ClusterIntegrations.Found)?.problem

/** Why Now's nodes or pods of the cluster in use could not be read, when it is the way or the credentials; read without asking for a read. */
@Composable
private fun connectionFailure(app: LookoutApplication, cluster: StoredCluster, inUse: Boolean): ReadFailure? {
  val data = remember(cluster.key, inUse) { if (inUse) app.data(cluster) else null }
  val nodes = data?.nodes?.last?.collectAsStateWithLifecycle()?.value
  val pods = data?.pods?.last?.collectAsStateWithLifecycle()?.value
  return (nodes?.error ?: pods?.error)?.takeIf { it.kind.connection }
}

/**
 * The way to the API server: why the cluster in use cannot be read, the one place that tells the
 * failure in its own words (under Details), then what is set about the way: the address the
 * kubeconfig gives when another is used, that the server's certificate is not checked, the name
 * asked of the server, the proxy (its password masked), and until when its client certificate is
 * valid. Then the [troubles] Now lists of the server. Nothing when there is nothing to tell.
 */
@Composable
private fun ConnectionFacts(cluster: StoredCluster, failure: ReadFailure?, troubles: List<AttentionItem>, now: Long) {
  val facts =
    listOfNotNull(
      cluster.address?.takeIf { cluster.moved }?.let { FactRow(stringResource(R.string.cluster_address_written), it, mono = true) },
      cluster.way?.tlsServerName?.let { FactRow(stringResource(R.string.cluster_tls_server_name), it, mono = true) },
      cluster.way?.proxy?.let { FactRow(stringResource(R.string.cluster_proxy), it, mono = true) },
    )
  val unchecked = cluster.way?.unchecked == true
  if (failure == null && facts.isEmpty() && cluster.ends == null && !unchecked && troubles.isEmpty()) return
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Section(stringResource(R.string.cluster_connection))
    failure?.let { ReadFailed(it, Modifier.padding(horizontal = 4.dp)) }
    if (unchecked) Box(Modifier.padding(horizontal = 4.dp)) { Caution(txt(R.string.way_unchecked)) }
    FlatRows(facts) { Fact(it) }
    cluster.ends?.let { end -> Labelled(stringResource(if (end.token) R.string.cluster_token else R.string.cluster_certificate)) { CertificateLine(end, now) } }
    for (trouble in troubles) {
      if (trouble is AttentionItem.ServerCertificate) Labelled(stringResource(R.string.now_server_certificate_title)) { CertificateLine(CertificateEnd(trouble.expires, CertificateEnd.KUBECONFIG_SOON), now) }
      if (trouble is AttentionItem.ClocksApart) ClocksApart(trouble)
    }
  }
}

@Composable
private fun Labelled(label: String, modifier: Modifier = Modifier, value: @Composable () -> Unit) {
  Column(modifier.heightIn(min = 48.dp).padding(start = 4.dp), verticalArrangement = Arrangement.Center) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    value()
  }
}

/** Which clock is ahead, with the page of Android that sets the one of this device. */
@Composable
private fun ClocksApart(item: AttentionItem.ClocksApart) {
  val context = LocalContext.current
  Row(verticalAlignment = Alignment.CenterVertically) {
    Labelled(stringResource(R.string.now_clock_title), Modifier.weight(1f)) {
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        HealthGlyph(Health.WARN)
        Text(item.said.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    deviceFixes(context)[Fix.DATE_SETTINGS]?.let { open -> TextButton(onClick = open, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.notice_fix_date)) } }
  }
}

/** What Now lists of the server of the cluster in use: a certificate near its end, a clock apart from that of this device. */
@Composable
private fun serverTroubles(app: LookoutApplication, cluster: StoredCluster, inUse: Boolean): List<AttentionItem> {
  if (!inUse) return emptyList()
  val data = remember(cluster.key) { app.data(cluster) }
  val certificate by data.watches.getValue(ClusterWatch.CERTIFICATE).collectOnPage()
  val clock by data.watches.getValue(ClusterWatch.CLOCK).collectOnPage()
  return certificate.value.orEmpty() + clock.value.orEmpty()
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
    if (config.insecureSkipTlsVerify) Box(Modifier.padding(horizontal = 4.dp)) { Caution(txt(R.string.way_issuer_unchecked)) }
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
  SwitchRow(stringResource(R.string.cluster_read_only), clusterKey in readOnly, { app.clusters.setReadOnly(clusterKey, it) }, supporting = stringResource(R.string.cluster_read_only_text), titleStyle = MaterialTheme.typography.titleSmall)
}

/**
 * The node shell pods Lookout created on this cluster and that are still there: each is a
 * privileged pod, so each is shown until it is gone, with Delete on its row.
 */
@Composable
private fun NodeShellPods(app: LookoutApplication, cluster: StoredCluster) {
  val data = remember(cluster.key) { app.data(cluster) }
  val pods by remember(data) { data.nodeShellPods() }.collectOnPage()
  val off = rememberActionsOff(cluster = cluster)
  var deleting by remember { mutableStateOf<NodeShellPod?>(null) }
  val scope = rememberCoroutineScope()
  val list = pods.value.orEmpty()
  // A cluster that refuses the list is told only when nothing was read before: most clusters have no such pod.
  // A failure of the way or the credentials is told once, under Connection.
  val failed = pods.error?.takeIf { pods.value == null && !it.kind.connection }
  if (list.isEmpty() && failed == null) return
  Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Section(stringResource(R.string.cluster_node_shells, list.size))
    failed?.let { ReadFailed(stringResource(R.string.cluster_node_shells_failed, it.line()), Modifier.padding(horizontal = 4.dp), it.kind.tone()) }
    if (list.isNotEmpty()) Text(stringResource(R.string.cluster_node_shells_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
    FlatRows(list) { pod ->
      Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Selectable(Modifier.weight(1f)) {
          Column {
            Text(pod.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
            Text(listOfNotNull(pod.namespace, pod.node, pod.phase, pod.created).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        CopyButton(stringResource(R.string.copy_pod_ref)) { "${pod.namespace}/${pod.name}" }
        TextButton(onClick = { deleting = pod }, enabled = off == null, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.write_delete), color = if (off != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error) }
      }
    }
  }
  deleting?.let { pod ->
    ConfirmWrite(WriteAction.DeleteNodeShell(pod.namespace, pod.name), null, data::write, cluster) { done ->
      deleting = null
      if (done != null) scope.launch { val _ = runCatching { data.refresh(data.nodeShellPods()) } }
    }
  }
}

@Composable
private fun TalosRow(app: LookoutApplication, clusterKey: String, onClick: () -> Unit) {
  val paired = talosPaired(app, clusterKey)
  NavRow(
    // The state in one line: the context in use and the roles of its certificate, as the Talos page tells them.
    if (paired != null) stringResource(R.string.cluster_talos_paired, (listOf(paired.context) + paired.certificate?.roles.orEmpty()).joinToString()) else stringResource(R.string.talos_not_paired),
    // The row shows unpaired only where the nodes report Talos.
    if (paired != null) "" else stringResource(R.string.settings_talos_unpaired),
    onClick = onClick,
  )
}

/** The talosconfig paired with the cluster [clusterKey], if any. */
@Composable
private fun talosPaired(app: LookoutApplication, clusterKey: String): StoredTalos? {
  val pairs by app.talos.pairs.collectAsStateWithLifecycle()
  val configs by app.talos.configs.collectAsStateWithLifecycle()
  return configs.firstOrNull { it.key == pairs[clusterKey] }
}

/** Why the context cannot open, with its line in the file, then what to do about it. */
@Composable
private fun BrokenNote(status: ContextStatus.Broken) {
  Selectable(Modifier.padding(horizontal = 4.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(status.problem.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
      status.fix?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
  }
}
