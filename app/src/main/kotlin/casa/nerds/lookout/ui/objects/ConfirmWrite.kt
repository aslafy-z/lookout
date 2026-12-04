package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeWrites
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch

/**
 * Names the change and its target, checks it with a server-side dry run, then asks for the
 * screen lock before sending it. [onDone] gets a message to show, or null when cancelled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmWrite(initial: WriteAction, cluster: String, gitOpsOwner: String?, writes: KubeWrites, onDone: (String?) -> Unit) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var replicas by remember { mutableIntStateOf((initial as? WriteAction.Scale)?.to ?: 0) }
  val action = if (initial is WriteAction.Scale) initial.copy(to = replicas) else initial
  var check by remember(action) { mutableStateOf<String?>(null) }
  var checkFailed by remember(action) { mutableStateOf(false) }
  var busy by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(action) {
    check = null
    runCatching { writes.apply(action, dryRun = true) }
      .onSuccess { check = context.getString(R.string.write_dry_run_ok); checkFailed = false }
      .onFailure { check = it.message; checkFailed = true }
  }

  ModalBottomSheet(onDismissRequest = { onDone(null) }) {
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
      Text(stringResource(titleOf(action)), style = MaterialTheme.typography.headlineSmall)
      Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
          Text(action.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium)
          Text(stringResource(R.string.write_target, action.namespace, cluster), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      Text(stringResource(effectOf(action)), style = MaterialTheme.typography.bodyMedium)
      if (action is WriteAction.Scale) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          FilledTonalButton(onClick = { if (replicas > 0) replicas-- }, modifier = Modifier.heightIn(min = 48.dp)) { Text("−") }
          Text(stringResource(R.string.write_replicas, action.from, replicas), style = MaterialTheme.typography.titleMedium)
          FilledTonalButton(onClick = { replicas++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text("+") }
        }
      }
      if (gitOpsOwner != null) {
        Text(stringResource(R.string.write_gitops, gitOpsOwner), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Text(check ?: stringResource(R.string.write_checking), style = MaterialTheme.typography.bodySmall, color = if (checkFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
      error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
      Button(
        enabled = !busy && check != null && !checkFailed && !(action is WriteAction.Scale && action.to == action.from),
        onClick = {
          busy = true
          error = null
          scope.launch {
            try {
              requireUnlock(context, context.getString(titleOf(action)), "${action.namespace}/${action.name} · $cluster")
              writes.apply(action, dryRun = false)
              onDone(context.getString(R.string.write_done, action.name))
            } catch (e: Exception) {
              error = e.message
            } finally {
              busy = false
            }
          }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
      ) {
        Text(stringResource(R.string.write_confirm))
      }
      TextButton(onClick = { onDone(null) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

private fun titleOf(a: WriteAction) =
  when (a) {
    is WriteAction.Restart -> R.string.write_restart_title
    is WriteAction.Scale -> R.string.write_scale_title
    is WriteAction.DeletePod -> R.string.write_delete_pod_title
  }

private fun effectOf(a: WriteAction) =
  when (a) {
    is WriteAction.Restart -> R.string.write_restart_effect
    is WriteAction.Scale -> R.string.write_scale_effect
    is WriteAction.DeletePod -> R.string.write_delete_pod_effect
  }
