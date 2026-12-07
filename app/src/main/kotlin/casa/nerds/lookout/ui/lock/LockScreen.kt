package casa.nerds.lookout.ui.lock

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.withResumed
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.authenticate
import casa.nerds.lookout.ui.components.canUnlock
import kotlinx.coroutines.launch

/**
 * Covers the app until the owner confirms; the app behind keeps loading so it is ready. While the
 * system's prompt is up it carries the icon and the title, so the screen behind stays empty; once
 * the prompt is closed the screen shows the app's own icon, the title and Unlock.
 */
@Composable
fun LockScreen() {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val title = stringResource(R.string.lock_title)
  var prompting by remember { mutableStateOf(true) }
  // One prompt at a time: a return while one is up does not stack a second.
  val asking = remember { booleanArrayOf(false) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  suspend fun unlock() {
    if (asking[0]) return
    // Without a screen lock nothing can be confirmed any more, so the lock cannot hold.
    if (!canUnlock(context)) {
      app.lock.setEnabled(false)
      return
    }
    asking[0] = true
    prompting = true
    try {
      // The system drops a prompt asked for before the app is in front: wait until it is.
      lifecycle.withResumed {}
      if (authenticate(context, title, null)) app.lock.unlocked()
    } finally {
      prompting = false
      asking[0] = false
    }
  }
  // At first sight, and again at each return that finds the app still locked.
  val asks by app.lock.asks.collectAsStateWithLifecycle()
  LaunchedEffect(asks) { unlock() }
  // Back leaves the app instead of reaching the screens behind the lock.
  BackHandler { (context as? Activity)?.moveTaskToBack(true) }
  Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
    if (!prompting) {
      Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        // The launcher icon itself, its two layers, so it is the icon the system prompt shows.
        Box(Modifier.size(96.dp).clip(CircleShape)) {
          Image(painterResource(R.drawable.ic_launcher_background), contentDescription = null, modifier = Modifier.fillMaxSize())
          Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.fillMaxSize())
        }
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Button(onClick = { scope.launch { unlock() } }) { Text(stringResource(R.string.lock_unlock)) }
      }
    }
  }
}
