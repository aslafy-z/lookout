package casa.nerds.lookout.ui.components

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import java.util.WeakHashMap

/**
 * Keeps what shows out of screenshots and of the recent apps while [on]: it is credentials. In a
 * sheet or a dialog, which is a window of its own, both it and the app under it are kept out: a
 * dialog takes the flag of the window under it each time it is drawn again. Counted per window,
 * so a screen that leaves does not clear the flag under the one that comes in, both secure.
 */
@Composable
fun SecureWindow(on: Boolean) {
  val app = LocalActivity.current?.window
  val own = (LocalView.current.parent as? DialogWindowProvider)?.window
  DisposableEffect(app, own, on) {
    val held = if (on) listOfNotNull(app, own).distinct() else emptyList()
    held.forEach(::hold)
    onDispose { held.forEach(::release) }
  }
}

private fun hold(window: Window) {
  val holders = (secureHolders[window] ?: 0) + 1
  secureHolders[window] = holders
  if (holders == 1) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
}

private fun release(window: Window) {
  val holders = (secureHolders[window] ?: 1) - 1
  if (holders > 0) secureHolders[window] = holders
  else {
    secureHolders.remove(window)
    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
  }
}

/** How many screens of each window ask for [SecureWindow]; touched on the main thread only. */
private val secureHolders = WeakHashMap<Window, Int>()
