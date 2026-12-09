package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.store.LogSelector
import casa.nerds.lookout.store.ThemeMode

/** The Theme setting: follow the phone, or stay light or dark. */
@Composable
fun ThemeSettings() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val mode by app.theme.mode.collectAsStateWithLifecycle()
  Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(stringResource(R.string.theme_setting), style = MaterialTheme.typography.titleMedium)
    val labels = listOf(ThemeMode.AUTO to R.string.theme_auto, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
      labels.forEachIndexed { i, (choice, label) ->
        SegmentedButton(selected = mode == choice, onClick = { app.theme.set(choice) }, shape = SegmentedButtonDefaults.itemShape(i, labels.size, Corners.inset)) { Text(stringResource(label)) }
      }
    }
  }
}

/** The log selector variant, to try each of issue #129 on a device. */
@Composable
fun LogSelectorSettings() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val selector by app.logSelector.selector.collectAsStateWithLifecycle()
  Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(stringResource(R.string.log_selector_setting), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.log_selector_about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val labels = listOf(LogSelector.CHIPS to R.string.log_selector_chips, LogSelector.TABS to R.string.log_selector_tabs, LogSelector.TWO_LEVEL to R.string.log_selector_two_level, LogSelector.HYBRID to R.string.log_selector_hybrid)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
      labels.forEachIndexed { i, (choice, label) ->
        SegmentedButton(selected = selector == choice, onClick = { app.logSelector.set(choice) }, shape = SegmentedButtonDefaults.itemShape(i, labels.size, Corners.inset)) { Text(stringResource(label), maxLines = 1) }
      }
    }
  }
}
