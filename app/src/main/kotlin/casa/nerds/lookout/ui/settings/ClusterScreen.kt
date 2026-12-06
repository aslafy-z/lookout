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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.data.ExecRecord
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.kube.NodeShellPod
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.ui.objects.ConfirmWrite
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.integrations.View
import casa.nerds.lookout.ui.integrations.rememberViews
import casa.nerds.lookout.oidc.OidcConfig
import casa.nerds.lookout.oidc.OidcStatus
import casa.nerds.lookout.ui.components.timeLeft
import casa.nerds.lookout.ui.oidc.SignInSheet
import casa.nerds.lookout.ui.oidc.needsSignIn
import casa.nerds.lookout.ui.oidc.rememberOidcSession
import casa.nerds.lookout.ui.theme.Mono
import androidx.compose.runtime.saveable.rememberSaveable
import casa.nerds.lookout.ui.components.Selectable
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

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(cluster?.context ?: key.clusterKey.substringAfter('/'), cluster?.server, onBack, titleIsData = true, subtitleIsData = true) {
      if (inUse) Box(Modifier.padding(end = 8.dp)) { StatusPill(stringResource(R.string.cluster_in_use), Health.OK) }
    }
    if (cluster == null) {
      Text(stringResource(R.string.cluster_gone), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
      return@Column
    }
    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      cluster.problem?.let { item { Selectable(Modifier.padding(horizontal = 4.dp)) { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } } }
      if (session != null && signIn != null) item { SignInFacts(session.config, signIn) }
      if (inUse) {
        item {
          val versions = clusterVersions()
          if (versions.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Section(stringResource(R.string.about_versions))
              VersionRows(versions)
            }
          }
        }
        item { Section(stringResource(R.string.fleet_integrations)) }
        item { IntegrationList(app, navigate) }
        item { Box(Modifier.padding(top = 16.dp)) { TalosRow(app) { navigate(TalosKey) } } }
      } else {
        item { Text(stringResource(R.string.cluster_not_in_use), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
      }
      item { Box(Modifier.padding(top = 16.dp)) { Section(stringResource(R.string.cluster_safety)) } }
      item { ReadOnlyRow(app, cluster.key) }
      if (inUse) item { NodeShellPods(app, cluster) }
      if (inUse) item { ShellSessions(app, cluster) }
    }
    val needsSignIn = signIn?.needsSignIn() == true
    ActionBar(
      listOfNotNull(
        if (inUse) PageAction(stringResource(R.string.integrations_rescan), ActionRole.READ) { scope.launch { runCatching { app.currentData()?.call(Priority.USER) { app.integrations.discover(it) } } } }
        else PageAction(stringResource(R.string.cluster_use), ActionRole.CHANGE, primary = true, enabled = cluster.problem == null) { app.clusters.select(cluster) },
        // What the page is opened for while the cluster in use waits for a sign-in.
        signIn?.let { PageAction(stringResource(if (it == OidcStatus.SignedOut) R.string.oidc_sign_in else R.string.oidc_sign_in_again), ActionRole.CHANGE, primary = inUse && needsSignIn) { signingIn = true } },
        signIn?.let { PageAction(stringResource(R.string.oidc_sign_out), ActionRole.DESTRUCTIVE, enabled = it != OidcStatus.SignedOut) { scope.launch { withContext(Dispatchers.IO) { session?.signOut() } } } },
        PageAction(stringResource(R.string.cluster_clear_cache), ActionRole.CHANGE) { clearing = true },
        PageAction(stringResource(R.string.cluster_remove), ActionRole.DESTRUCTIVE) { removing = true },
      ),
      notice = if (cleared) stringResource(R.string.cluster_cache_cleared) else null,
    )
  }
  if (signingIn && cluster != null) SignInSheet(cluster) { signingIn = false }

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
 * shows where turning it off changes the app, "found" otherwise.
 */
@Composable
private fun IntegrationList(app: LookoutApplication, navigate: (NavKey) -> Unit) {
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val disabled by app.integrations.disabled.collectAsStateWithLifecycle()
  val problem by app.integrations.problem.collectAsStateWithLifecycle()
  val views = rememberViews()
  val list = found?.filter { it.kind != IntegrationKind.TALOS }
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    problem?.let { Text(stringResource(R.string.integrations_problem, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp)) }
    when {
      list == null -> if (problem == null) Text(stringResource(R.string.settings_integrations_looking), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
      list.isEmpty() -> Text(stringResource(R.string.integrations_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
      else -> {
        list.forEach { integration ->
          IntegrationRow(integration, enabled = integration.id !in disabled, view = views.firstOrNull { it.kind == integration.kind }, onOpen = navigate) { app.integrations.setEnabled(integration, it) }
        }
        Text(stringResource(R.string.integrations_generic), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp))
      }
    }
  }
}

/** [view] is the screen the integration adds while it is on: the row opens it, behind a chevron. */
@Composable
private fun IntegrationRow(integration: Integration, enabled: Boolean, view: View?, onOpen: (NavKey) -> Unit, onToggle: (Boolean) -> Unit) {
  val shape = RoundedCornerShape(16.dp)
  val open = view?.let { Modifier.clip(shape).clickable(onClickLabel = stringResource(R.string.cluster_integration_open, it.title)) { onOpen(it.key) } } ?: Modifier
  Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).then(open)) {
    Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Column(Modifier.weight(1f)) {
        Text(integration.kind.title, style = MaterialTheme.typography.titleSmall)
        Text(integration.service?.toString() ?: integration.detail, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
      }
      // Before the switch, so the switches of every row stay in one column.
      if (view != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
      if (integration.kind.switchable) Switch(checked = enabled, onCheckedChange = onToggle)
      else Text(stringResource(R.string.cluster_integration_found), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 4.dp))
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
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
      Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
        SignInFact(stringResource(R.string.oidc_issuer), config.issuer, mono = true)
        SignInFact(stringResource(R.string.oidc_client), config.clientId, mono = true)
        when {
          status == OidcStatus.SignedOut -> SignInFact(stringResource(R.string.oidc_state), stringResource(R.string.oidc_state_signed_out))
          status.needsSignIn(now) -> SignInFact(stringResource(R.string.oidc_state), stringResource(R.string.oidc_state_lapsed, who ?: stringResource(R.string.oidc_who_unknown)))
          else -> SignInFact(stringResource(R.string.oidc_signed_in_as), who ?: stringResource(R.string.oidc_who_unknown), mono = who != null)
        }
        if (status is OidcStatus.SignedIn && !status.needsSignIn(now)) {
          val left = status.expiresAt?.let { it - now }
          SignInFact(
            stringResource(R.string.oidc_expires),
            when {
              left == null -> stringResource(R.string.oidc_expires_unknown)
              left <= 0 -> stringResource(R.string.oidc_expires_renewing)
              status.renews -> stringResource(R.string.oidc_expires_renews, timeLeft(left))
              else -> stringResource(R.string.oidc_expires_ends, timeLeft(left))
            },
          )
        }
      }
    }
  }
}

@Composable
private fun SignInFact(label: String, value: String, mono: Boolean = false) {
  Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Selectable { Text(value, fontFamily = if (mono) Mono else null, style = MaterialTheme.typography.bodyMedium) }
    }
    CopyButton(label) { value }
  }
}

/** Blocks every change Lookout can make to this cluster, the shell included. */
@Composable
private fun ReadOnlyRow(app: LookoutApplication, clusterKey: String) {
  val readOnly by app.clusters.readOnly.collectAsStateWithLifecycle()
  val on = clusterKey in readOnly
  Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
    Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.cluster_read_only), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.cluster_read_only_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Switch(checked = on, onCheckedChange = { app.clusters.setReadOnly(clusterKey, it) })
    }
  }
}

/**
 * The node shell pods Lookout created on this cluster and that are still there: each is a
 * privileged pod, so each is shown until it is gone, with Delete on its card.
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
  Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Section(stringResource(R.string.cluster_node_shells, list.size))
    failed?.let { Text(stringResource(R.string.cluster_node_shells_failed, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
    if (list.isNotEmpty()) Text(stringResource(R.string.cluster_node_shells_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
    list.forEach { pod ->
      Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
  }
  deleting?.let { pod ->
    ConfirmWrite(WriteAction.DeleteNodeShell(pod.namespace, pod.name), cluster.context, null, data::write) { done ->
      deleting = null
      if (done != null) scope.launch { runCatching { data.refresh(data.nodeShellPods()) } }
    }
  }
}

/** The shell sessions opened on this cluster and the changes asked of its Talos machines, newest first: where, what was run, how it ended. Never output. */
@Composable
private fun ShellSessions(app: LookoutApplication, cluster: StoredCluster) {
  val records by produceState(emptyList<ExecRecord>(), cluster.key) { value = app.data(cluster).execRecords().asReversed() }
  if (records.isEmpty()) return
  Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(Modifier.weight(1f)) { Section(stringResource(R.string.cluster_shell_sessions, records.size)) }
      CopyButton(stringResource(R.string.cluster_shell_sessions_copy)) { records.joinToString("\n\n") { describe(it) } }
    }
    records.take(SHOWN_SESSIONS).forEach { record ->
      Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Selectable(Modifier.padding(12.dp)) { Text(describe(record), fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
      }
    }
  }
}

/** One session as plain text, ready to paste. */
private fun describe(r: ExecRecord): String = buildString {
  append(java.time.Instant.ofEpochMilli(r.startedAt).atZone(java.time.ZoneId.systemDefault()).format(SESSION_TIME))
  append("  ")
  val talos = r.talosDebug
  if (r.mode == ExecRecord.MODE_TALOS_CALL) {
    // One call, not a session: the machine, the call with its fields, and how the machine answered.
    append("Talos call · machine ").append(r.node.orEmpty()).append("\n").append(r.argv.joinToString(" · "))
    append(" · ").append(r.drop ?: if (r.exit == 0) "accepted" else "no answer kept")
    return@buildString
  }
  if (talos != null) {
    append("Talos debug · machine ").append(r.node.orEmpty()).append(" · ").append(talos.image).append(" · ").append(talos.profile)
  } else {
    r.node?.let { append("node ").append(it).append(" · ") }
    append(r.namespace).append('/').append(r.pod).append(" · ").append(r.container)
  }
  append("\n").append(r.argv.joinToString(" ").ifEmpty { "(the image's own command)" }).append(" · ").append(r.durationMs / 1000).append(" s")
  r.exit?.let { append(" · exit ").append(it) }
  r.drop?.let { append(" · ").append(it) }
  r.commands.forEach { c -> append("\n$ ").append(c.line).append(c.exit?.let { "  (exit $it)" } ?: c.drop?.let { "  ($it)" }.orEmpty()) }
}

private val SESSION_TIME = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** The newest sessions shown; Copy takes them all. */
private const val SHOWN_SESSIONS = 20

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
