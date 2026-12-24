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
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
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
 * the prompt is closed the screen shows the app's own icon, the title and Unlock. It is a window
 * of its own, made last, so it stands over the sheets and dialogs that were open, which keep what
 * was typed in them ([casa.nerds.lookout.ui.components.UnderLock]). Back is [onBack]: it leaves
 * the app instead of reaching the screens behind the lock.
 */
@Composable
fun LockScreen(onBack: (() -> Unit)? = null) {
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
  val leave: () -> Unit = onBack ?: { (context as? Activity)?.moveTaskToBack(true) }
  LockWindow(leave) {
    if (!prompting) {
      Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
        // The launcher icon itself, its two layers, so it is the icon the system prompt shows.
        Box(Modifier.size(96.dp).clip(CircleShape)) {
          Image(painterResource(R.drawable.ic_launcher_background), contentDescription = null, modifier = Modifier.fillMaxSize())
          Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.fillMaxSize())
        }
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Button(onClick = { scope.launch { unlock() } }) { Text(stringResource(R.string.lock_unlock)) }
      }
    }
  }
}

/** The window of the lock: [content] on the app's background, over every other window of the app, with [onBack] for Back. */
@Composable
internal fun LockWindow(onBack: () -> Unit, content: @Composable () -> Unit) {
  BackHandler { onBack() }
  val background = MaterialTheme.colorScheme.background
  // The app's own window is covered too: its first frame back is drawn before the window of the lock is there.
  Surface(color = background, modifier = Modifier.fillMaxSize()) {}
  Dialog(onDismissRequest = onBack, properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    val view = LocalView.current
    val dark = background.luminance() <= 0.5f
    SideEffect {
      (view.parent as? DialogWindowProvider)?.window?.let { window ->
        // It comes and goes at once: a fade would show what it covers.
        window.setWindowAnimations(0)
        window.setDimAmount(0f)
        WindowCompat.getInsetsController(window, view).apply {
          isAppearanceLightStatusBars = !dark
          isAppearanceLightNavigationBars = !dark
        }
      }
    }
    Surface(color = background, modifier = Modifier.fillMaxSize()) { content() }
  }
}
