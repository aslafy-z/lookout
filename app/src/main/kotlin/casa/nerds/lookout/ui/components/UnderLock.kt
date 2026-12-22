package casa.nerds.lookout.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication

/**
 * Where every window of the app over a page (a sheet, a dialog, the YAML editor) is made. One
 * open when the app locks stays, with what was typed in it, under the lock's own window. One
 * that would open while it is locked, as a restored page asks for, waits: it would stand over it.
 */
@Composable
fun UnderLock(window: @Composable () -> Unit) {
  val app = LocalContext.current.applicationContext as? LookoutApplication
  val locked = app?.lock?.locked?.collectAsStateWithLifecycle()?.value == true
  var opened by remember { mutableStateOf(!locked) }
  LaunchedEffect(locked) { if (!locked) opened = true }
  if (opened) window()
}
