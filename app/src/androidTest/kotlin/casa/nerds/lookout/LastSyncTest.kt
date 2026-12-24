package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.integrations.ArgoConditions
import casa.nerds.lookout.integrations.ArgoOperation
import casa.nerds.lookout.ui.integrations.LastSync
import casa.nerds.lookout.ui.theme.LookoutTheme
import java.time.Instant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The message under "Last sync" on an Argo CD app's page: what a tap on its row shows of it. */
class LastSyncTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val now = Instant.parse("2026-12-24T15:00:00Z")

  private val long =
    "one or more objects failed to apply, reason: admission webhook \"validate.policy.example.com\" denied the request: " +
      "Deployment shop/web is refused: container web runs as root, container web has no memory limit, " +
      "container metrics has no memory limit, the image registry.example.com/shop/web is not signed (retried 5 times)."

  private fun show(phase: String, message: String) {
    val op = ArgoOperation(phase = phase, message = message, startedAt = "2026-12-24T14:50:00Z", finishedAt = "2026-12-24T14:55:00Z")
    rule.setContent { LookoutTheme(dark = true) { Box(Modifier.width(360.dp)) { LastSync(op, failed = 0, now) {} } } }
  }

  /** Whether [text], on screen, ends before its last word. */
  private fun cut(text: String): Boolean {
    val layouts = mutableListOf<TextLayoutResult>()
    rule.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
    return layouts.single().hasVisualOverflow
  }

  private fun tap(phase: String) {
    rule.onNodeWithText(phase, substring = true, useUnmergedTree = true).performClick()
    rule.waitForIdle()
  }

  @Test
  fun aTapShowsTheWholeMessageOfASyncThatFailed() {
    show("Failed", long)
    // The row tells the cause alone, without the steps Argo CD writes before it.
    val cause = ArgoConditions.cause(long)
    assertTrue("cut at first", cut(cause))
    tap("Failed")
    assertFalse("whole after a tap", cut(long))
    tap("Failed")
    assertTrue("cut again after another", cut(cause))
  }

  @Test
  fun aMessageThatFitsHasNothingToUnfold() {
    show("Succeeded", "successfully synced (all tasks run)")
    assertFalse(cut("successfully synced (all tasks run)"))
    rule.onNodeWithContentDescription("Unfold the details", useUnmergedTree = true).assertDoesNotExist()
  }
}
