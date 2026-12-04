package casa.nerds.lookout.ui.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.store.AppLock
import casa.nerds.lookout.ui.components.authenticate
import casa.nerds.lookout.ui.components.canUnlock
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlinx.coroutines.launch

/** Turning the lock on or off asks for the owner too: otherwise anyone holding the phone could. */
@Composable
private fun rememberLockToggle(): (Boolean) -> Unit {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val title = stringResource(R.string.lock_confirm)
  return { on -> scope.launch { if (authenticate(context, title, null)) app.lock.setEnabled(on) } }
}

/** The App lock row of Settings: on or off, and how long away before it locks again. */
@Composable
fun LockSettings() {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val enabled by app.lock.enabled.collectAsStateWithLifecycle()
  val delay by app.lock.delayMs.collectAsStateWithLifecycle()
  val possible = canUnlock(context)
  val toggle = rememberLockToggle()
  Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text(stringResource(R.string.lock_setting), style = MaterialTheme.typography.titleMedium)
          Text(
            stringResource(if (possible) R.string.lock_setting_text else R.string.lock_needs_screen_lock),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(checked = enabled, onCheckedChange = toggle, enabled = possible || enabled)
      }
      if (enabled) {
        Text(stringResource(R.string.lock_after), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val labels = listOf(R.string.lock_now, R.string.lock_1m, R.string.lock_5m, R.string.lock_15m)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
          AppLock.DELAYS.forEachIndexed { i, ms ->
            SegmentedButton(selected = delay == ms, onClick = { app.lock.setDelay(ms) }, shape = SegmentedButtonDefaults.itemShape(i, AppLock.DELAYS.size)) { Text(stringResource(labels[i])) }
          }
        }
      }
    }
  }
}

/** Now's first-run suggestion, until the lock is on or the owner says not now. */
@Composable
fun LockSuggestion(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val enabled by app.lock.enabled.collectAsStateWithLifecycle()
  val dismissed by app.lock.suggestionDismissed.collectAsStateWithLifecycle()
  if (enabled || dismissed || !canUnlock(context)) return
  val toggle = rememberLockToggle()
  Surface(shape = RoundedCornerShape(24.dp), color = LookoutTheme.colors.machineContainer, modifier = modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text(stringResource(R.string.lock_suggest_title), style = MaterialTheme.typography.titleMedium, color = LookoutTheme.colors.onMachineContainer)
      Text(stringResource(R.string.lock_suggest_text), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.onMachineContainer)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { toggle(true) }) { Text(stringResource(R.string.lock_turn_on)) }
        TextButton(onClick = app.lock::dismissSuggestion) { Text(stringResource(R.string.lock_not_now)) }
      }
    }
  }
}
