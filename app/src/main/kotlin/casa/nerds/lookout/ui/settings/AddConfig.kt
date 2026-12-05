package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.LookoutTheme

/**
 * The one way a config gets in, wherever it is offered: what it is for, then a file or the
 * clipboard. A kubeconfig is the main action of its screen (filled button). A talosconfig is
 * [machine]: optional, in the Talos colors, with a quieter button.
 */
@Composable
fun AddConfigCard(title: String, text: String, onFile: () -> Unit, onPaste: () -> Unit, machine: Boolean = false, enabled: Boolean = true) {
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = if (machine) LookoutTheme.colors.machineContainer else MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium, color = if (machine) LookoutTheme.colors.onMachineContainer else MaterialTheme.colorScheme.onSurface)
      Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val file = stringResource(R.string.config_choose_file)
        if (machine) FilledTonalButton(onClick = onFile, enabled = enabled) { Text(file) } else Button(onClick = onFile, enabled = enabled) { Text(file) }
        OutlinedButton(onClick = onPaste, enabled = enabled) { Text(stringResource(R.string.fleet_paste)) }
      }
    }
  }
}

/** What the last import did or why it failed, shown next to the card that started it. */
@Composable
fun ImportNotice(text: String) {
  Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
}
