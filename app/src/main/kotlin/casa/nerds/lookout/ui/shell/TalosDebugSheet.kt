package casa.nerds.lookout.ui.shell

import casa.nerds.lookout.ui.components.text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.TalosDebugShells
import casa.nerds.lookout.navigation.ShellKey
import casa.nerds.lookout.navigation.TalosDebugTarget
import casa.nerds.lookout.talos.DebugProfile
import casa.nerds.lookout.talos.PullState
import casa.nerds.lookout.talos.TalosDebug
import casa.nerds.lookout.talos.TalosDebugRun
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.components.rememberProductionCheck
import casa.nerds.lookout.ui.components.ProductionField
import casa.nerds.lookout.ui.components.OnCluster

/**
 * Offers a debug shell on the Talos machine named [machine], reached through [node]: what
 * `talosctl debug` does. It names the machine, says what the shell can reach, lets the image,
 * the profile and the arguments be set, and shows the calls as they will be sent; the Talos
 * API has no dry run. The button asks for the screen lock, has the machine pull the image, and
 * hands the shell to open to [onOpen]. [onCancel] closes the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TalosDebugSheet(node: String?, machine: String, onOpen: (ShellKey) -> Unit, onCancel: () -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val cluster = remember { app.clusters.selected.value } ?: return
  val production = rememberProductionCheck(cluster)
  val data = remember { app.data(cluster) }
  var profile by remember { mutableStateOf(DebugProfile.PRIVILEGED) }
  // Each profile keeps its own image and arguments: what suits one does not run under the other.
  var images by remember { mutableStateOf(DebugProfile.entries.associateWith { app.shellSettings.talosDebugImage(cluster.key, it.name) ?: it.image }) }
  var arguments by remember { mutableStateOf(DebugProfile.entries.associateWith { it.args.joinToString(" ") }) }
  var busy by remember { mutableStateOf(false) }
  var pull by remember { mutableStateOf<PullState?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  val image = images.getValue(profile)
  val run = TalosDebugRun(node, image.trim(), profile, TalosDebug.args(arguments.getValue(profile)))
  val title = stringResource(R.string.talos_debug_title)

  val sheet = rememberSheetState()
  Sheet(onDismissRequest = onCancel, sheetState = sheet, changes = true) {
    // The buttons stay in view under the part that scrolls: a long request never hides them.
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.headlineSmall)
        OnCluster(production)
        Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
              Selectable { Text(machine, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
              Text(
                listOfNotNull(stringResource(R.string.talos_debug_target), node).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            CopyButton(machine) { machine }
          }
        }
        Text(stringResource(R.string.talos_debug_risk), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          DebugProfile.entries.forEach { p -> FilterChip(selected = profile == p, onClick = { profile = p }, enabled = !busy, label = { Text(stringResource(if (p == DebugProfile.PRIVILEGED) R.string.talos_debug_profile_privileged else R.string.talos_debug_profile_host_ns)) }) }
        }
        Text(stringResource(if (profile == DebugProfile.PRIVILEGED) R.string.talos_debug_privileged else R.string.talos_debug_host_ns), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Field(stringResource(R.string.debug_image), image, enabled = !busy, KeyboardType.Uri) { images = images + (profile to it) }
        Field(stringResource(R.string.talos_debug_args), arguments.getValue(profile), enabled = !busy, KeyboardType.Ascii) { arguments = arguments + (profile to it) }
        Text(stringResource(if (profile == DebugProfile.PRIVILEGED) R.string.talos_debug_args_hint else R.string.talos_debug_args_hint_host), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.talos_debug_lasts), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Details(listOf(stringResource(if (profile == DebugProfile.PRIVILEGED) R.string.talos_debug_privileged_detail else R.string.talos_debug_host_ns_detail), stringResource(R.string.talos_debug_lasts_detail)))
        val shown = TalosDebug.shown(run).text()
        Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
          Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(stringResource(R.string.write_request), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
              Selectable { Text(shown, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
            }
            CopyButton(stringResource(R.string.write_request)) { shown }
          }
        }
      }
      if (!Terminals.available) Text(stringResource(R.string.talos_debug_no_terminal), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      if (image.isBlank()) Text(stringResource(R.string.talos_debug_image_missing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      pull?.let { state ->
        Text(pullLine(state, run.image), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ProgressBar(if (state.total > 0) ({ state.bytes.toFloat() / state.total }) else null)
      }
      ProductionField(production, enabled = !busy)
      error?.let { Selectable { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } }
      Button(
        enabled = !busy && image.isNotBlank() && Terminals.available && production.passes,
        onClick = {
          busy = true
          error = null
          scope.launch {
            try {
              val asked = run
              val proof = requireUnlock(context, title, machine, cluster)
              var last = PullState()
              // The pull opens the machine's shell window too: its shell opens without a second prompt.
              data.talosDebug.pull(asked, machine, proof).conflate().collect {
                last = it
                pull = it
              }
              val stored = last.name?.takeIf { it.isNotEmpty() } ?: asked.image
              // Kept once the machine has the image: a mistyped one is not offered again.
              app.shellSettings.setTalosDebugImage(cluster.key, asked.profile.name, asked.image)
              onOpen(ShellKey(namespace = "", pod = machine, container = TalosDebugShells.CONTAINER, shell = asked.args, terminal = true, talos = TalosDebugTarget(machine, asked, stored)))
            } catch (e: Exception) {
              error = e.message
            } finally {
              busy = false
              pull = null
            }
          }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
      ) {
        Text(stringResource(R.string.talos_debug_unlock_run))
      }
      TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

/** How far the pull of [image] is, on one line. */
@Composable
private fun pullLine(state: PullState, image: String): String =
  when {
    state.layers.isEmpty() -> stringResource(R.string.talos_debug_pulling, image)
    state.total > 0 -> stringResource(R.string.talos_debug_pulling_bytes, image, state.ready, state.layers.size, bytes(state.bytes.toDouble()), bytes(state.total.toDouble()))
    else -> stringResource(R.string.talos_debug_pulling_layers, image, state.ready, state.layers.size)
  }
