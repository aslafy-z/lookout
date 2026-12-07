package casa.nerds.lookout.ui.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ExecTarget
import casa.nerds.lookout.data.ShellPlace
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.navigation.ShellKey
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/** What a page offers to add a debug container next to a container of [pod], or to open again the one that runs there. */
fun debugLabel(pod: KubePod): Int = if (ShellChoice.debugContainers(pod).isNotEmpty()) R.string.debug_title_running else R.string.debug_action

/**
 * A debug container asked for from a page: next to [container] of [pod], or next to the one
 * picked among its running containers and sidecars when [container] is null and it runs more
 * than one. [DebugContainerSheet] adds it, or finds the one that runs, behind the device
 * unlock; [onDone] then gets the shell to open in it, or null when cancelled.
 */
@Composable
fun DebugContainerFlow(pod: KubePod, container: String?, onDone: (ShellKey?) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = remember { app.clusters.selected.value } ?: return
  val running = pod.runningContainers
  var picked by remember { mutableStateOf(container ?: running.singleOrNull()) }
  val namespace = pod.metadata.namespace.orEmpty()
  val next = picked
  if (next == null) {
    DebugTargetPicker(running) { chosen -> if (chosen == null) onDone(null) else picked = chosen }
    return
  }
  DebugContainerSheet(ExecTarget(namespace, pod.metadata.name, next)) { name ->
    if (name == null) {
      onDone(null)
    } else {
      // The sheet asked for the unlock before adding the container, or before opening the one that runs.
      app.shell.unlock(ShellPlace(cluster.key, ExecTarget(namespace, pod.metadata.name, name)))
      onDone(ShellKey(namespace, pod.metadata.name, name, ShellChoice.command(ShellChoice.SHELLS.first(), Terminals.available), Terminals.available))
    }
  }
}

/** Which of [containers] a debug container goes next to, one row each; [onPick] gets null when cancelled. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DebugTargetPicker(containers: List<String>, onPick: (String?) -> Unit) {
  ModalBottomSheet(onDismissRequest = { onPick(null) }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(stringResource(R.string.debug_title), style = MaterialTheme.typography.headlineSmall)
      Text(stringResource(R.string.debug_pick), style = MaterialTheme.typography.bodyMedium)
      // Flat rows on the sheet: a row's own surface would stand out from the sheet as a card.
      FlatRows(containers) { c ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(Corners.inset).clickable { onPick(c) }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(c, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
        }
      }
      TextButton(onClick = { onPick(null) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}
