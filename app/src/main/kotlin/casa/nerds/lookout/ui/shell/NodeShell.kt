package casa.nerds.lookout.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import casa.nerds.lookout.ui.components.PaneDialog
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ExecTarget
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.ShellPlace
import casa.nerds.lookout.kube.KubeNodeShell
import casa.nerds.lookout.kube.NodeShellPod
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.navigation.ShellKey
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.objects.ConfirmWrite
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.components.OnCluster

/**
 * Offers a shell on [node]: names the node, says what a privileged pod there can reach, shows
 * the exact Pod it creates, checks it with a server-side dry run, then asks for the screen lock,
 * creates the pod and waits for it to run. A node shell pod already running on the node is used
 * again instead. On a [silent] node, whose kubelet does not answer, it says that the pod will not start yet. [onOpen] gets the shell to open; [onDelete] a pod that was created but does
 * not start, for the page to offer its deletion; [onCancel] closes the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeShellSheet(node: String, silent: Boolean, onOpen: (ShellKey) -> Unit, onDelete: (NodeShellPod) -> Unit, onCancel: () -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val cluster = remember { app.clusters.selected.value } ?: return
  val data = remember { app.data(cluster) }
  // A name serves once: a pod that was created keeps it, whether or not it then starts.
  var suffix by remember { mutableStateOf(KubeNodeShell.newSuffix()) }
  val name = KubeNodeShell.name(node, suffix)
  var namespace by remember { mutableStateOf(app.shellSettings.nodeNamespace(cluster.key) ?: KubeNodeShell.DEFAULT_NAMESPACE) }
  var image by remember { mutableStateOf(app.shellSettings.nodeImage(cluster.key) ?: KubeNodeShell.DEFAULT_IMAGE) }
  var terminal by remember { mutableStateOf(Terminals.available) }
  var check by remember { mutableStateOf<String?>(null) }
  var checkFailed by remember { mutableStateOf(false) }
  var request by remember { mutableStateOf<Sent?>(null) }
  var busy by remember { mutableStateOf(false) }
  // The pod just created, while it starts.
  var starting by remember { mutableStateOf<String?>(null) }
  // The pod just created that does not start.
  var stuck by remember { mutableStateOf<NodeShellPod?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  // Looked up once: the node shell pod that already runs on this node, or that none does. A cluster that refuses the list has none to show.
  val running by produceState<Result<NodeShellPod?>?>(null, node) { value = runCatching { data.call(Priority.USER) { kube -> kube.nodeShell.list() }.lastOrNull { it.node == node && it.running && it.built } } }
  val reuse = running?.getOrNull()
  val unlocked by app.shell.open.collectAsStateWithLifecycle()
  val filled = namespace.isNotBlank() && image.isNotBlank()

  LaunchedEffect(namespace, image, name, running) {
    check = null
    request = null
    if (running == null || reuse != null || !filled) return@LaunchedEffect
    // The fields are being typed: the API server is asked once they stand still.
    delay(CHECK_AFTER_MS)
    runCatching { data.nodeShells.create(namespace.trim(), name, node, image.trim(), dryRun = true, proof = null) }
      .onSuccess {
        request = it
        check = context.getString(R.string.write_dry_run_ok)
        checkFailed = false
      }
      .onFailure {
        check = it.message
        checkFailed = true
      }
  }

  val sheet = rememberSheetState()
  // The sheet opens before the request and the check are known, and does not grow by itself when they come in.
  LaunchedEffect(request, check, error, reuse) { sheet.expand() }
  Sheet(onDismissRequest = onCancel, sheetState = sheet, marked = cluster) {
    // The buttons stay in view under the part that scrolls: a long request never hides them.
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      val title = stringResource(if (reuse != null) R.string.node_shell_title_running else R.string.node_shell_title)
      Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        OnCluster(cluster)
        Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
              Selectable { Text(node, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
              Text(stringResource(R.string.node_shell_target), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            CopyButton(stringResource(R.string.copy_node_name)) { node }
          }
        }
        Text(stringResource(R.string.node_shell_risk), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        if (silent) Text(stringResource(R.string.node_shell_silent), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthWarn)
        if (reuse != null) {
          Text(stringResource(R.string.node_shell_running, reuse.namespace, reuse.name), style = MaterialTheme.typography.bodyMedium)
        } else {
          Field(stringResource(R.string.node_shell_namespace), namespace, enabled = !busy, KeyboardType.Ascii) { namespace = it }
          Text(stringResource(R.string.node_shell_namespace_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Field(stringResource(R.string.debug_image), image, enabled = !busy, KeyboardType.Uri) { image = it }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(selected = terminal, onClick = { terminal = true }, enabled = Terminals.available, label = { Text(stringResource(R.string.shell_mode_terminal)) })
          FilterChip(selected = !terminal, onClick = { terminal = false }, label = { Text(stringResource(R.string.shell_mode_line)) })
        }
        if (reuse == null) Text(stringResource(R.string.node_shell_lasts), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Details(listOfNotNull(if (reuse == null) stringResource(R.string.node_shell_lasts_detail) else null, stringResource(R.string.node_shell_talos)))
        if (reuse == null) {
          request?.let { sent ->
            Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
              Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  Text(stringResource(R.string.write_request), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  Selectable {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                      Text("${sent.method} ${sent.path}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                      sent.body?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
                    }
                  }
                }
                CopyButton(stringResource(R.string.copy_request)) { listOfNotNull("${sent.method} ${sent.path}", sent.body).joinToString("\n") }
              }
            }
          }
        }
      }
      val status =
        when {
          starting != null -> stringResource(R.string.node_shell_starting, starting.orEmpty())
          running == null -> stringResource(R.string.write_checking)
          reuse != null -> null
          namespace.isBlank() -> stringResource(R.string.node_shell_namespace_missing)
          image.isBlank() -> stringResource(R.string.node_shell_image_missing)
          else -> check ?: stringResource(R.string.write_checking)
        }
      // What the API server answered to a refused dry run is its message; the other states are the sheet's own words.
      status?.let { Selectable(enabled = checkFailed && starting == null && filled) { Text(it, style = MaterialTheme.typography.bodySmall, color = if (checkFailed && starting == null && filled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) } }
      error?.let { Selectable { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } }
      stuck?.let { pod ->
        Text(stringResource(R.string.node_shell_stuck, pod.namespace, pod.name), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(
          onClick = { onDelete(pod) },
          enabled = !busy,
          colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
          modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) {
          Text(stringResource(R.string.write_delete_pod))
        }
      }
      val place = reuse?.let { ShellPlace(cluster.key, ExecTarget(it.namespace, it.name, KubeNodeShell.CONTAINER)) }
      Button(
        enabled = !busy && (reuse != null || (filled && check != null && !checkFailed)),
        onClick = {
          busy = true
          error = null
          scope.launch {
            try {
              val argv = ShellChoice.command(NODE_SHELL, terminal)
              if (reuse != null && place != null) {
                if (!app.shell.covers(place)) data.unlockShell(place.target, requireUnlock(context, title, node, cluster))
                onOpen(ShellKey(reuse.namespace, reuse.name, KubeNodeShell.CONTAINER, argv, terminal, node))
              } else {
                val ns = namespace.trim()
                val chosen = image.trim()
                val created = name
                // The creation opens the new pod's shell window too: its shell opens without a second prompt.
                data.nodeShells.create(ns, created, node, chosen, dryRun = false, proof = requireUnlock(context, title, node, cluster))
                suffix = KubeNodeShell.newSuffix()
                stuck = null
                starting = created
                try {
                  data.nodeShells.awaitRunning(ns, created)
                } catch (e: Exception) {
                  stuck = NodeShellPod(ns, created, node, "Pending", null)
                  throw e
                }
                // Kept once they gave a pod that runs: a mistyped image is not offered again.
                app.shellSettings.setNodeShell(cluster.key, ns, chosen)
                onOpen(ShellKey(ns, created, KubeNodeShell.CONTAINER, argv, terminal, node))
              }
            } catch (e: Exception) {
              error = e.message
            } finally {
              busy = false
              starting = null
            }
          }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
      ) {
        Text(stringResource(if (reuse == null) R.string.node_shell_unlock_create else if (unlocked == place) R.string.shell_connect else R.string.shell_unlock_connect))
      }
      TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

/** One labelled line of text to edit, in the sheet's own shape. */
@Composable
internal fun Field(label: String, value: String, enabled: Boolean, keyboard: KeyboardType, onChange: (String) -> Unit) {
  Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  InsetField(
    value = value,
    onValueChange = onChange,
    enabled = enabled,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = keyboard),
  )
}

/**
 * What Back does on the shell screen of [key]. A node shell does not leave at once: it asks
 * whether to delete its pod, which goes through the confirmation of any removal, or to keep it.
 * Any other shell leaves with [onBack].
 */
@Composable
internal fun leavingNodeShell(key: ShellKey, onBack: () -> Unit): () -> Unit {
  val node = key.node ?: return onBack
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = remember { app.clusters.selected.value } ?: return onBack
  var asking by remember { mutableStateOf(false) }
  var deleting by remember { mutableStateOf(false) }
  BackHandler(enabled = !asking && !deleting) { asking = true }
  if (asking) {
    PaneDialog(
      onDismissRequest = { asking = false },
      title = { Text(stringResource(R.string.node_shell_leave_title)) },
      text = { Text(stringResource(R.string.node_shell_leave_text, key.pod, node)) },
      confirmButton = {
        TextButton(onClick = {
          asking = false
          deleting = true
        }) { Text(stringResource(R.string.write_delete_pod), color = MaterialTheme.colorScheme.error) }
      },
      dismissButton = {
        TextButton(onClick = {
          asking = false
          onBack()
        }) { Text(stringResource(R.string.node_shell_leave_keep)) }
      },
    )
  }
  if (deleting) {
    ConfirmWrite(WriteAction.DeleteNodeShell(key.namespace, key.pod), null, app.data(cluster)::write, cluster) { done ->
      deleting = false
      if (done != null) onBack()
    }
  }
  return { asking = true }
}

/**
 * The question before a way out of two panes closes [shell] beside the list: a row of the list, a
 * tab, Settings, or a switch to the cluster named [switchTo]. [onLeave] closes it, [onCancel]
 * keeps it. A node shell asks what becomes of its pod, as its own Back does: Delete pod goes
 * through the confirmation of any removal (dry run, unlock, read-only) before it leaves.
 */
@Composable
internal fun ClosingShell(shell: ShellKey, switchTo: String?, onLeave: () -> Unit, onCancel: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = remember { app.clusters.selected.value }
  val node = shell.node?.takeIf { cluster != null }
  var deleting by remember(shell) { mutableStateOf(false) }
  if (deleting && node != null && cluster != null) {
    ConfirmWrite(WriteAction.DeleteNodeShell(shell.namespace, shell.pod), null, app.data(cluster)::write, cluster) { done ->
      deleting = false
      if (done != null) onLeave() else onCancel()
    }
    return
  }
  val closes = stringResource(if (switchTo != null) R.string.shell_switch_text else if (node != null) R.string.shell_close_node_text else R.string.shell_close_text)
  PaneDialog(
    onDismissRequest = onCancel,
    title = { Text(if (switchTo != null) stringResource(R.string.link_switch_title, switchTo) else stringResource(if (node != null) R.string.node_shell_leave_title else R.string.shell_close_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(closes)
        if (node != null) Text(stringResource(R.string.node_shell_leave_text, shell.pod, node))
      }
    },
    confirmButton = {
      if (node != null) TextButton(onClick = { deleting = true }) { Text(stringResource(R.string.write_delete_pod), color = MaterialTheme.colorScheme.error) }
      else TextButton(onClick = onLeave) { Text(stringResource(if (switchTo != null) R.string.link_switch else R.string.shell_close)) }
    },
    dismissButton = {
      Row {
        TextButton(onClick = onCancel) { Text(stringResource(R.string.write_cancel)) }
        if (node != null) TextButton(onClick = onLeave) { Text(stringResource(R.string.node_shell_leave_keep)) }
      }
    },
  )
}

/** What runs in a node shell pod: the shell of its own image. */
private const val NODE_SHELL = "sh"

private const val CHECK_AFTER_MS = 400L
