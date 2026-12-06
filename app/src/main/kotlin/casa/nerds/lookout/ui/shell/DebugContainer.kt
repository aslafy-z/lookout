package casa.nerds.lookout.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ExecTarget
import casa.nerds.lookout.data.ShellPlace
import casa.nerds.lookout.kube.KubeDebug
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Offers a debug container next to [target]'s container, whose image has no shell: names the
 * pod and the image, says that the container cannot be taken out again, checks the change with
 * a server-side dry run that also gives the exact request to show, then asks for the screen
 * lock and adds it. A debug container already running there is used again instead. [onDone]
 * gets the name of the container to open a shell in, or null when cancelled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DebugContainerSheet(target: ExecTarget, onDone: (String?) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val cluster = remember { app.clusters.selected.value } ?: return
  val debug = remember { app.data(cluster).debug }
  // A name serves once: a container that was added keeps it, whether or not it then starts.
  var name by remember { mutableStateOf(KubeDebug.newName()) }
  var image by remember { mutableStateOf(app.shellSettings.debugImage(cluster.key) ?: KubeDebug.DEFAULT_IMAGE) }
  var check by remember { mutableStateOf<String?>(null) }
  var checkFailed by remember { mutableStateOf(false) }
  var request by remember { mutableStateOf<Sent?>(null) }
  var busy by remember { mutableStateOf(false) }
  // The container just added, while it starts.
  var starting by remember { mutableStateOf<String?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  // Looked up once: the one debug container that already runs here, or that none does.
  val running by produceState<Result<String?>?>(null, target) { value = runCatching { debug.running(target) } }
  val reuse = running?.getOrNull()

  LaunchedEffect(image, name, running) {
    check = null
    request = null
    if (running == null || reuse != null || image.isBlank()) return@LaunchedEffect
    // The image is being typed: the API server is asked once it stands still.
    delay(CHECK_AFTER_MS)
    runCatching { debug.add(target, name, image.trim(), dryRun = true) }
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

  val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  // The sheet opens before the request and the check are known, and does not grow by itself when they come in.
  LaunchedEffect(request, check, error, reuse) { sheet.expand() }
  ModalBottomSheet(onDismissRequest = { onDone(null) }, sheetState = sheet) {
    Column(
      Modifier.dropsSelectionOnTapOutside().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding(),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      val title = stringResource(if (reuse != null) R.string.debug_title_running else R.string.debug_title)
      Text(title, style = MaterialTheme.typography.headlineSmall)
      Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            Selectable { Text(target.pod, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
            Text(stringResource(R.string.write_target, target.namespace, cluster.context), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.debug_next_to, target.container), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          CopyButton(target.pod) { target.pod }
        }
      }
      if (reuse != null) {
        Text(stringResource(R.string.debug_running, reuse), style = MaterialTheme.typography.bodyMedium)
      } else {
        Text(stringResource(R.string.debug_warning), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.debug_image), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
          Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
              value = image,
              onValueChange = { image = it },
              enabled = !busy,
              singleLine = true,
              textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontFamily = Mono),
              cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
              keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
              modifier = Modifier.fillMaxWidth(),
            )
          }
        }
        request?.let { sent ->
          Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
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
              CopyButton(stringResource(R.string.write_request)) { listOfNotNull("${sent.method} ${sent.path}", sent.body).joinToString("\n") }
            }
          }
        }
      }
      val status =
        when {
          starting != null -> stringResource(R.string.debug_starting, starting.orEmpty())
          running == null -> stringResource(R.string.write_checking)
          reuse != null -> null
          image.isBlank() -> stringResource(R.string.debug_image_missing)
          else -> check ?: stringResource(R.string.write_checking)
        }
      // What the API server answered to a refused dry run is its message; the other states are the sheet's own words.
      status?.let { Selectable(enabled = checkFailed && starting == null) { Text(it, style = MaterialTheme.typography.bodySmall, color = if (checkFailed && starting == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) } }
      error?.let { Selectable { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } }
      Button(
        enabled = !busy && (reuse != null || (check != null && !checkFailed)),
        onClick = {
          busy = true
          error = null
          scope.launch {
            try {
              if (reuse != null) {
                if (!app.shell.covers(ShellPlace(cluster.key, target.copy(container = reuse)))) requireUnlock(context, title, "${target.namespace}/${target.pod} · $reuse · ${cluster.context}")
                onDone(reuse)
              } else {
                val chosen = image.trim()
                val added = name
                requireUnlock(context, title, "${target.namespace}/${target.pod} · ${target.container} · ${cluster.context}")
                debug.add(target, added, chosen, dryRun = false)
                name = KubeDebug.newName()
                app.shellSettings.setDebugImage(cluster.key, chosen)
                starting = added
                debug.awaitRunning(target, added)
                onDone(added)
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
        Text(stringResource(if (reuse != null) R.string.shell_unlock_connect else R.string.debug_unlock_add))
      }
      TextButton(onClick = { onDone(null) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

private const val CHECK_AFTER_MS = 400L
