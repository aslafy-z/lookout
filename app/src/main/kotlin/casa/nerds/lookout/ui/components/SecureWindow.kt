package casa.nerds.lookout.ui.components

import android.app.Activity
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.store.Screenshots
import java.util.WeakHashMap
import kotlinx.coroutines.delay

/**
 * Keeps what shows out of screenshots and of the recent apps while [on]: it is credentials. In a
 * sheet or a dialog, which is a window of its own, both it and the app under it are kept out: a
 * dialog takes the flag of the window under it each time it is drawn again. Counted per window,
 * so a screen that leaves does not clear the flag under the one that comes in, both secure.
 *
 * The owner can allow screenshots ([casa.nerds.lookout.store.Screenshots]): for good in Settings,
 * or from the toast that shows here when one was refused. From Android 14 the system tells the
 * app of those the person takes with the buttons of the device, refused or not, and tells the
 * person that it did: so it is asked only while a credential shows and is kept out.
 */
@Composable
fun SecureWindow(on: Boolean) {
  val app = LocalActivity.current?.window
  val own = (LocalView.current.parent as? DialogWindowProvider)?.window
  val context = LocalContext.current
  val lookout = context.applicationContext as LookoutApplication
  val screenshots = lookout.screenshots
  val always by screenshots.always.collectAsStateWithLifecycle()
  val once by screenshots.once.collectAsStateWithLifecycle()
  val secure = on && !always && !once
  DisposableEffect(app, own, secure) {
    val held = if (secure) listOfNotNull(app, own).distinct() else emptyList()
    held.forEach(::hold)
    onDispose { held.forEach(::release) }
  }
  if (!on) return
  val part = remember { Any() }
  DisposableEffect(part) {
    screenshots.shown(part)
    onDispose { screenshots.hidden(part) }
  }
  // Several parts can show at once: the one on top speaks for all, in its own window.
  val parts by screenshots.secret.collectAsStateWithLifecycle()
  if (parts.lastOrNull() !== part || always) return
  val activity = LocalActivity.current
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && activity != null) {
    LifecycleStartEffect(activity) {
      // Over the lock there is nothing to allow.
      val tried = Activity.ScreenCaptureCallback { if (!lookout.lock.locked.value) screenshots.tried() }
      activity.registerScreenCaptureCallback(activity.mainExecutor, tried)
      onStopOrDispose { activity.unregisterScreenCaptureCallback(tried) }
    }
  }
  if (once) LaunchedEffect(Unit) {
    delay(Screenshots.ONCE_MS)
    screenshots.onceOver()
  }
  val refused by screenshots.refused.collectAsStateWithLifecycle()
  if (refused) RefusedToast(screenshots)
}

/** Says that a screenshot was refused, and offers to allow the next one or all of them. In a window of its own, so it takes no place on the page. */
@Composable
private fun RefusedToast(screenshots: Screenshots) {
  val accessibility = LocalAccessibilityManager.current
  LaunchedEffect(Unit) {
    delay(accessibility?.calculateRecommendedTimeoutMillis(TOAST_MS, containsIcons = true, containsText = true, containsControls = true) ?: TOAST_MS)
    screenshots.dismiss()
  }
  val lift = with(LocalDensity.current) { ABOVE_BARS.roundToPx() }
  Popup(popupPositionProvider = remember(lift) { AboveBars(lift) }) {
    val colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)
    Snackbar(
      modifier = Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
      action = {
        // One under the other at a large font.
        FlowRow(horizontalArrangement = Arrangement.End) {
          TextButton(onClick = { screenshots.setAlways(true) }, colors = colors) { Text(stringResource(R.string.screenshots_always)) }
          TextButton(onClick = screenshots::allowOnce, colors = colors) { Text(stringResource(R.string.screenshots_once)) }
        }
      },
      dismissAction = {
        IconButton(onClick = screenshots::dismiss) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.screenshots_dismiss)) }
      },
      actionOnNewLine = true,
    ) {
      Text(stringResource(R.string.screenshots_refused))
    }
  }
}

/** Centered at the bottom of the window, over the tab bar or the buttons of an editor. */
private class AboveBars(private val lift: Int) : PopupPositionProvider {
  override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
    IntOffset((windowSize.width - popupContentSize.width) / 2, (windowSize.height - popupContentSize.height - lift).coerceAtLeast(0))
}

private val ABOVE_BARS = 88.dp

private const val TOAST_MS = 15_000L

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
