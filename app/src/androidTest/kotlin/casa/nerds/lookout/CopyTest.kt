package casa.nerds.lookout

import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import casa.nerds.lookout.ui.components.ClipLimit
import casa.nerds.lookout.ui.components.copyToClipboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** A copy crosses to the system in one transaction, which ends the app when it is too large: only a device tells. */
class CopyTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private fun copied(): String? = rule.activity.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

  @Test
  fun aTextAsLongAsTheLimitIsCopied() {
    val text = "é".repeat(ClipLimit.CHARACTERS)
    rule.runOnUiThread { copyToClipboard(rule.activity, "log", text) }
    rule.waitForIdle()
    var held: String? = null
    rule.runOnUiThread { held = copied() }
    assertEquals(text.length, held?.length)
  }

  @Test
  fun aLargerOneIsRefusedAndTheAppGoesOn() {
    var told = false
    rule.runOnUiThread { copyToClipboard(rule.activity, "log", "x".repeat(5_000_000)) { told = true } }
    rule.waitForIdle()
    assertTrue(told)
  }
}
