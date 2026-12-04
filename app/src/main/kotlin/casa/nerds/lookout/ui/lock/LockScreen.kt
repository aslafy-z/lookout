package casa.nerds.lookout.ui.lock

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.authenticate
import casa.nerds.lookout.ui.components.canUnlock
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlinx.coroutines.launch

/** Covers the app until the owner confirms; the app behind keeps loading so it is ready. */
@Composable
fun LockScreen() {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val title = stringResource(R.string.lock_title)
  suspend fun unlock() {
    // Without a screen lock nothing can be confirmed any more, so the lock cannot hold.
    if (!canUnlock(context)) {
      app.lock.setEnabled(false)
      return
    }
    if (authenticate(context, title, null)) app.lock.unlocked()
  }
  LaunchedEffect(Unit) { unlock() }
  // Back leaves the app instead of reaching the screens behind the lock.
  BackHandler { (context as? Activity)?.moveTaskToBack(true) }
  Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
      Icon(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, tint = LookoutTheme.colors.machine, modifier = Modifier.size(96.dp))
      Text(title, style = MaterialTheme.typography.headlineSmall)
      Text(stringResource(R.string.lock_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Button(onClick = { scope.launch { unlock() } }) { Text(stringResource(R.string.lock_unlock)) }
    }
  }
}
