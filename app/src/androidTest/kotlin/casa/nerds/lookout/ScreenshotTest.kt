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

  /** Power and volume down, held together. */
  private fun take() {
    val out = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keycombination -t 1000 26 25")
    out.use { FileInputStream(it.fileDescriptor).readBytes() }
  }

  /** Not told of the screenshot, or told and not showing it: the state of the app at the end of the wait tells which. */
  private fun waitFor(what: String, done: () -> Boolean) {
    try {
      rule.waitUntil(20_000, done)
    } catch (e: ComposeTimeoutException) {
      val on = rule.activity.getSystemService(PowerManager::class.java).isInteractive
      val app = "refused=${screenshots.refused.value} once=${screenshots.once.value} secure=$secure"
      throw AssertionError("$what: not after 20 s ($app, focus=${rule.activity.hasWindowFocus()}, screen on=$on)", e)
    }
  }

  private fun waitForToast(which: String) = waitFor("the toast of the $which screenshot") { rule.onAllNodesWithText("Allow the next").fetchSemanticsNodes().isNotEmpty() }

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

    take()
    waitForToast("first")
    rule.onNodeWithText("Allow the next").performClick()
    rule.waitForIdle()
    assertFalse("the next is allowed", secure)

    take()
    waitFor("credentials kept out again after the allowed screenshot") { secure }

    take()
    waitForToast("third")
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
}
