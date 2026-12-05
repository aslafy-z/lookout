package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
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
import casa.nerds.lookout.store.ThemeMode

/** The Theme card of Settings: follow the phone, or stay light or dark. */
@Composable
fun ThemeSettings() {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val mode by app.theme.mode.collectAsStateWithLifecycle()
  Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Column {
        Text(stringResource(R.string.theme_setting), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.theme_setting_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      val labels = listOf(ThemeMode.AUTO to R.string.theme_auto, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark)
      SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, (choice, label) ->
          SegmentedButton(selected = mode == choice, onClick = { app.theme.set(choice) }, shape = SegmentedButtonDefaults.itemShape(i, labels.size)) { Text(stringResource(label)) }
        }
      }
    }
  }
}
