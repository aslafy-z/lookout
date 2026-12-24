package casa.nerds.lookout

import android.os.PowerManager
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import casa.nerds.lookout.ui.components.SecureWindow
import casa.nerds.lookout.ui.theme.LookoutTheme
import java.io.FileInputStream
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** A screenshot of a page that shows credentials, taken with the buttons of the device: only the system says whether the app hears of it. */
class ScreenshotTest {
  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val screenshots
    get() = (rule.activity.application as LookoutApplication).screenshots

  private val secure
    get() = rule.activity.window.attributes.flags and FLAG_SECURE != 0

  @Before @After fun none() = rule.runOnUiThread { screenshots.setAlways(false) }

  private fun shell(command: String): String {
    val out = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    return out.use { FileInputStream(it.fileDescriptor).readBytes() }.decodeToString()
  }

  /**
   * Presses power and volume down together until [done]. The emulator of the CI sometimes tells
   * the app nothing of a press that follows a screenshot: a person presses again. After the last
   * one, the state of the app and what the system logged say who missed it.
   */
  private fun take(what: String, done: () -> Boolean) {
    var last: ComposeTimeoutException? = null
    repeat(PRESSES) {
      shell("input keycombination -t 1000 26 25")
      try {
        rule.waitUntil(WAIT_MS, done)
        return
      } catch (e: ComposeTimeoutException) {
        last = e
      }
    }
    val on = rule.activity.getSystemService(PowerManager::class.java).isInteractive
    val app = "refused=${screenshots.refused.value} once=${screenshots.once.value} secure=$secure"
    val system = shell("logcat -d -t 4000").lines().filter { "screenshot" in it.lowercase() }.takeLast(12).joinToString(" | ")
    throw AssertionError("$what: not after $PRESSES presses ($app, focus=${rule.activity.hasWindowFocus()}, screen on=$on), system: $system", last)
  }

  private fun takeRefused(which: String) = take("the toast of the $which screenshot") { rule.onAllNodesWithText("Allow the next").fetchSemanticsNodes().isNotEmpty() }

  @Test
  fun aRefusedScreenshotCanBeAllowedOnceThenAlways() {
    var shows by mutableStateOf(true)
    rule.setContent {
      LookoutTheme(dark = true) {
        Text("password")
        SecureWindow(shows)
      }
    }
    rule.waitForIdle()
    assertTrue(secure)

    takeRefused("first")
    rule.onNodeWithText("Allow the next").performClick()
    rule.waitForIdle()
    assertFalse("the next is allowed", secure)

    take("credentials kept out again after the allowed screenshot") { secure }

    takeRefused("third")
    rule.onNodeWithText("Always allow").performClick()
    rule.waitForIdle()
    assertFalse("all are allowed", secure)
    assertTrue(screenshots.always.value)

    rule.runOnUiThread { screenshots.setAlways(false) }
    rule.waitForIdle()
    assertTrue("turned off in Settings", secure)
    shows = false
    rule.waitForIdle()
    assertFalse("nothing shows", secure)
  }

  private companion object {
    /** With their waits, under the [casa.nerds.lookout.store.Screenshots.ONCE_MS] after which an allowed screenshot is over by itself. */
    const val PRESSES = 3

    /** Longer than the system takes to tell the app on a slow emulator. */
    const val WAIT_MS = 12_000L
  }
}
