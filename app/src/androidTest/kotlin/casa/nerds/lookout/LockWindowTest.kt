package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import casa.nerds.lookout.store.AppLock
import casa.nerds.lookout.ui.components.PaneDialog
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.lock.LockWindow
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What stands over what when the app locks: windows have no place in the semantics tree, so the screen itself is read. */
class LockWindowTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  /** How many of the screen's pixels, one in ten each way, are of the dialog or the sheet. */
  private fun dialogPixels(): Int {
    rule.waitForIdle()
    val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
    return (0 until screen.width step 10).sumOf { x -> (0 until screen.height step 10).count { y -> screen.getPixel(x, y) == Color.Magenta.toArgb() } }
  }

  @Test
  fun theLockStandsOverADialogThatWasOpen() {
    var locked by mutableStateOf(false)
    rule.setContent {
      LookoutTheme(dark = true) {
        Box(Modifier.fillMaxSize()) {
          PaneDialog(onDismissRequest = {}, confirmButton = {}, text = { Box(Modifier.size(200.dp).background(Color.Magenta)) })
          if (locked) LockWindow({}) {}
        }
      }
    }
    rule.waitUntil(5_000) { dialogPixels() > 0 }
    locked = true
    rule.waitUntil(5_000) { dialogPixels() == 0 }
    locked = false
    rule.waitUntil(5_000) { dialogPixels() > 0 }
  }

  /** A sheet is a window of its own, as the editor and every change asked from one are. */
  @OptIn(ExperimentalMaterial3Api::class)
  @Test
  fun theLockStandsOverASheetThatWasOpen() {
    var locked by mutableStateOf(false)
    rule.setContent {
      LookoutTheme(dark = true) {
        Box(Modifier.fillMaxSize()) {
          Sheet(onDismissRequest = {}) { Box(Modifier.size(200.dp).background(Color.Magenta)) }
          if (locked) LockWindow({}) {}
        }
      }
    }
    rule.waitUntil(5_000) { dialogPixels() > 0 }
    locked = true
    rule.waitUntil(5_000) { dialogPixels() == 0 }
    locked = false
    rule.waitUntil(5_000) { dialogPixels() > 0 }
  }

  /** A page restored while the app is locked asks for its sheet at once: it waits for the lock to go. */
  @OptIn(ExperimentalMaterial3Api::class)
  @Test
  fun aSheetAskedForWhileLockedWaits() {
    val lock = (rule.activity.application as LookoutApplication).lock
    try {
      rule.runOnUiThread {
        lock.setEnabled(true)
        lock.setDelay(0)
        lock.onLeave()
        lock.onReturn()
      }
      assertTrue(lock.locked.value)
      rule.setContent { LookoutTheme(dark = true) { Box(Modifier.fillMaxSize()) { Sheet(onDismissRequest = {}) { Box(Modifier.size(200.dp).background(Color.Magenta)) } } } }
      Thread.sleep(1_500)
      assertEquals(0, dialogPixels())
      rule.runOnUiThread { lock.unlocked() }
      rule.waitUntil(5_000) { dialogPixels() > 0 }
    } finally {
      rule.runOnUiThread {
        lock.setEnabled(false)
        lock.setDelay(AppLock.DEFAULT_DELAY)
      }
    }
  }
}
