package casa.nerds.lookout.ui.shell

import casa.nerds.lookout.ui.components.AnswerError
import casa.nerds.lookout.ui.components.NoImeLearning
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.components.tone
import casa.nerds.lookout.ui.components.ReadFailed
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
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
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ShellPlace
import casa.nerds.lookout.kube.ExecAccess
import casa.nerds.lookout.kube.KubeDebug
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.navigation.ShellKey
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.oidc.SignInFirst
import casa.nerds.lookout.ui.oidc.rememberSignIn
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners

/**
 * Names where a shell is about to open and with which command, checks what can be checked
 * without running anything (the right to exec, the container's state), then asks for the screen
 * lock unless this container's shell is unlocked already. [onDone] gets the session to open, or
 * null when cancelled. [pods] are the pods to pick from, [container] the one to start on.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShellConnect(pods: List<KubePod>, container: String?, onDone: (ShellKey?) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val cluster = remember { app.clusters.selected.value } ?: return
  var pod by remember { mutableStateOf(ShellChoice.pod(pods)) }
  val target = pod ?: return
  var picked by remember(target) { mutableStateOf(ShellChoice.container(target, container)) }
  var shell by remember { mutableStateOf(ShellChoice.SHELLS.first()) }
  var terminal by remember { mutableStateOf(Terminals.available) }
  var custom by remember { mutableStateOf<String?>(null) }
  var busy by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }

  val namespace = target.metadata.namespace.orEmpty()
  val name = picked.orEmpty()
  val status = (target.status.containerStatuses + target.status.initContainerStatuses + target.status.ephemeralContainerStatuses).firstOrNull { it.name == name }
  val running = status?.state?.running != null
  val argv = custom?.let(ShellChoice::argv) ?: ShellChoice.command(shell, terminal)
  val place = ShellPlace(cluster.key, ExecTarget(namespace, target.metadata.name, name))
  val unlocked by app.shell.open.collectAsStateWithLifecycle()
  val access by produceState(Loaded<ExecAccess>(), cluster, namespace) { app.data(cluster).mayExec(namespace).state.collect { value = it } }
  val denied = access.value?.allowed == false
  val signIn = rememberSignIn(cluster) { error = null }

  Sheet(onDismissRequest = { onDone(null) }, sheetState = rememberSheetState()) {
    Column(
      Modifier.dropsSelectionOnTapOutside().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      SheetTitle(stringResource(R.string.shell_connect_title))
      Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            Selectable { Text(target.metadata.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
            Text(stringResource(R.string.write_target, namespace, app.clusters.nameOf(cluster)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          CopyButton(stringResource(R.string.copy_pod_name)) { target.metadata.name }
        }
      }
      if (pods.size > 1) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          items(pods, key = { "p-" + it.metadata.name }) { p ->
            FilterChip(
              selected = p.metadata.name == target.metadata.name,
              onClick = { pod = p },
              enabled = p.runningContainers.isNotEmpty(),
              label = { Text(p.metadata.name.substringAfterLast('-'), fontFamily = Mono) },
            )
          }
        }
      }
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ShellChoice.containers(target), key = { "c-$it" }) { c -> FilterChip(selected = c == name, onClick = { picked = c }, label = { Text(c, fontFamily = Mono) }) }
        // A debug container added earlier and still running: its shell opens with one unlock.
        items(ShellChoice.debugContainers(target), key = { "d-$it" }) { c ->
          FilterChip(selected = c == name, onClick = { picked = c }, label = { Text(stringResource(R.string.shell_debug_chip, c.removePrefix(KubeDebug.NAME_PREFIX)), fontFamily = Mono) })
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = terminal, onClick = { terminal = true }, enabled = Terminals.available, label = { Text(stringResource(R.string.shell_mode_terminal)) })
        FilterChip(selected = !terminal, onClick = { terminal = false }, label = { Text(stringResource(R.string.shell_mode_line)) })
      }
      Text(
        ShellChoice.hint(terminal, Terminals.available).text(),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ShellChoice.SHELLS.forEach { choice ->
          FilterChip(
            selected = custom == null && shell == choice,
            onClick = {
              shell = choice
              custom = null
            },
            label = { Text(choice, fontFamily = Mono) },
          )
        }
        FilterChip(selected = custom != null, onClick = { custom = custom ?: argv.joinToString(" ") }, label = { Text(stringResource(R.string.shell_custom)) })
      }
      custom?.let { typed ->
        NoImeLearning {
          InsetField(
            value = typed,
            onValueChange = { custom = it },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
          )
        }
        Text(stringResource(if (terminal) R.string.shell_custom_hint_terminal else R.string.shell_custom_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      val shown = ShellChoice.show(argv, if (terminal) null else stringResource(R.string.shell_argv_line))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Selectable(Modifier.weight(1f)) { Text(shown, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
        CopyButton(stringResource(R.string.shell_argv)) { shown }
      }
      val loaded = access
      val (check, failed) =
        when {
          !running -> stringResource(R.string.shell_check_stopped, name, status?.state?.waiting?.reason ?: status?.state?.terminated?.reason ?: "Waiting") to true
          loaded.value?.allowed == true -> stringResource(R.string.shell_check_ok, namespace, name) to false
          denied -> (loaded.value?.reason?.let { stringResource(R.string.shell_check_denied_reason, namespace, it) } ?: stringResource(R.string.shell_check_denied, namespace)) to true
          loaded.error != null -> stringResource(R.string.shell_check_unknown, loaded.error.line(), name) to false
          else -> stringResource(R.string.shell_checking) to false
        }
      val unread = loaded.error.takeIf { running && loaded.value == null }
      // No See access: on a phone the cluster page replaces this page and drops the sheet with what was typed in it; beside it, the sheet would cover it.
      if (signIn != null) Unit
      else if (unread != null) ReadFailed(check, tone = unread.kind.tone())
      else Text(check, style = MaterialTheme.typography.bodySmall, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
      Text(stringResource(R.string.shell_warning), style = MaterialTheme.typography.bodyMedium)
      if (signIn == null) error?.let { AnswerError(it) }
      val title = stringResource(R.string.shell_connect_title)
      if (signIn != null) SignInFirst(signIn)
      else Button(
        enabled = !busy && running && !denied && argv.isNotEmpty(),
        onClick = {
          busy = true
          error = null
          scope.launch {
            try {
              if (!app.shell.covers(place)) app.data(cluster).unlockShell(place.target, requireUnlock(context, title, "$namespace/${target.metadata.name} · $name", cluster))
              onDone(ShellKey(namespace, target.metadata.name, name, argv, terminal))
            } catch (e: Exception) {
              error = e.message
            } finally {
              busy = false
            }
          }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
      ) {
        Text(stringResource(if (unlocked == place) R.string.shell_connect else R.string.shell_unlock_connect))
      }
      TextButton(onClick = { onDone(null) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}
