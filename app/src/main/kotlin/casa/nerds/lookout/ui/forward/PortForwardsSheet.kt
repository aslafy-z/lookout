package casa.nerds.lookout.ui.forward

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.PortForward
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.ui.settings.NavRow
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.flow.MutableStateFlow

/** Whether the list of the port-forwards that run is asked for: by its row, by a notification, by a forward just started. */
object ForwardsList {
  val open = MutableStateFlow(false)
}

/**
 * On Now while port-forwards run, of any cluster: how many and where they listen, opening their
 * list. Draws nothing when none runs.
 */
@Composable
fun PortForwardsRow(modifier: Modifier = Modifier) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val forwards by app.forwards.running.collectAsStateWithLifecycle()
  if (forwards.isEmpty()) return
  Row(
    modifier.fillMaxWidth().clip(Corners.inset).clickable { ForwardsList.open.value = true }.heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Icon(painterResource(R.drawable.ic_forward), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
    Column(Modifier.weight(1f)) {
      Text(pluralStringResource(R.plurals.forwards_running, forwards.size, forwards.size), style = MaterialTheme.typography.titleSmall)
      Text(forwards.joinToString(" · ") { it.address }, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
  }
}

/**
 * The one list of the port-forwards that run, of every cluster: what each leads to, where it
 * listens, its connections, Open in browser for an HTTP port and Stop. Shown over any screen
 * once asked for through [ForwardsList], never over the app lock.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PortForwardsHost() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val open by ForwardsList.open.collectAsStateWithLifecycle()
  val locked by app.lock.locked.collectAsStateWithLifecycle()
  if (!open || locked) return
  val forwards by app.forwards.running.collectAsStateWithLifecycle()
  ModalBottomSheet(onDismissRequest = { ForwardsList.open.value = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(
      Modifier.dropsSelectionOnTapOutside().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding(),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(stringResource(R.string.forwards_title), style = MaterialTheme.typography.headlineSmall)
      if (forwards.isEmpty()) Text(stringResource(R.string.forwards_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      forwards.forEach { forward -> ForwardCard(forward) { app.forwards.stop(forward.id) } }
    }
  }
}

@Composable
private fun ForwardCard(forward: PortForward, onStop: () -> Unit) {
  val context = LocalContext.current
  var noBrowser by remember { mutableStateOf(false) }
  Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Selectable {
        Column {
          Text(forward.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium)
          Text(stringResource(R.string.write_target, forward.target.namespace, forward.cluster), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          if (forward.target.service != null) {
            Text(stringResource(R.string.forward_to_pod, forward.target.pod, forward.target.port), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
      }
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(stringResource(R.string.forwards_local), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Selectable { Text(forward.url ?: forward.address, fontFamily = Mono, style = MaterialTheme.typography.bodyLarge) }
        }
        CopyButton(stringResource(R.string.forwards_local)) { forward.url ?: forward.address }
      }
      Text(
        stringResource(R.string.forwards_connections, pluralStringResource(R.plurals.forwards_open, forward.open, forward.open), forward.served),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      forward.problem?.let { Selectable { Text(stringResource(R.string.forwards_problem, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
      if (noBrowser) Text(stringResource(R.string.oidc_no_browser), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      Row(Modifier.padding(top = 4.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        forward.url?.let { url ->
          FilledTonalButton(onClick = { noBrowser = !openBrowser(context, url) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.forwards_open_browser), maxLines = 1) }
        }
        OutlinedButton(
          onClick = onStop,
          colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
          modifier = Modifier.heightIn(min = 48.dp),
        ) {
          Text(stringResource(R.string.forwards_stop), maxLines = 1)
        }
      }
    }
  }
}
