package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.STACKED_FONT

/**
 * The one way a config gets in, wherever it is offered: a flat row with what it is, then a file,
 * the clipboard or a QR code, under the words at a large font. File is the filled button while the
 * row is the [primary] action of its screen.
 */
@Composable
fun AddConfigRow(title: String, text: String, onFile: () -> Unit, onPaste: () -> Unit, onScan: () -> Unit, primary: Boolean = false) {
  if (LocalDensity.current.fontScale >= STACKED_FONT) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      AddConfigButtons(onFile, onPaste, onScan, primary = primary)
    }
    return
  }
  Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    ConfigWays(onFile, onPaste, onScan, primary, enabled = true, Modifier)
  }
}

/**
 * File, Paste and Scan side by side, each a third of the width: the ways in under a section
 * title that says which config they add.
 */
@Composable
fun AddConfigButtons(onFile: () -> Unit, onPaste: () -> Unit, onScan: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true) {
  Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { ConfigWays(onFile, onPaste, onScan, primary, enabled, Modifier.weight(1f)) }
}

/** The three ways a config gets in, in the same order wherever they show; [each] sizes a button. */
@Composable
private fun ConfigWays(onFile: () -> Unit, onPaste: () -> Unit, onScan: () -> Unit, primary: Boolean, enabled: Boolean, each: Modifier) {
  val padding = PaddingValues(horizontal = 16.dp)
  val size = each.heightIn(min = 48.dp)
  val file = stringResource(R.string.config_file)
  if (primary) Button(onClick = onFile, enabled = enabled, contentPadding = padding, modifier = size) { Text(file) }
  else FilledTonalButton(onClick = onFile, enabled = enabled, contentPadding = padding, modifier = size) { Text(file) }
  FilledTonalButton(onClick = onPaste, enabled = enabled, contentPadding = padding, modifier = size) { Text(stringResource(R.string.fleet_paste)) }
  FilledTonalButton(onClick = onScan, enabled = enabled, contentPadding = padding, modifier = size) { Text(stringResource(R.string.import_scan)) }
}

/** What the last import did or why it failed, shown next to the row that started it. */
@Composable
fun ImportNotice(text: String) {
  Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
}

/** The demo cluster, offered beside the configs until it is added: [onExplore] adds it and puts it in use. */
@Composable
fun DemoOfferRow(onExplore: () -> Unit) {
  Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(stringResource(R.string.demo_offer_title), style = MaterialTheme.typography.titleMedium)
      Text(stringResource(R.string.demo_offer_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    FilledTonalButton(onClick = onExplore, contentPadding = PaddingValues(horizontal = 16.dp), modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.demo_offer_open)) }
  }
}
