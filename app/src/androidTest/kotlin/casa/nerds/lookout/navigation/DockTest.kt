package casa.nerds.lookout.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollToIndex
import casa.nerds.lookout.ui.logs.LOG_LINES
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The dock on a tall window with two panes, with the demo cluster: its states, Back through them,
 * and a log that keeps its own state across the whole window. Run on a tablet held upright (800 x
 * 1280 dp, say); skipped on any window that does not dock.
 */
class DockTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private fun text(id: Int) = rule.activity.getString(id)

  private fun waitFor(text: String, byDescription: Boolean = false) =
    rule.waitUntil(15_000) { (if (byDescription) rule.onAllNodesWithContentDescription(text) else rule.onAllNodesWithText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

  private fun gone(description: String) = rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isEmpty() }

  /** [text] is not on screen: not drawn, or drawn out of sight. */
  private fun notShown(text: String) {
    val nodes = rule.onAllNodesWithText(text, substring = true)
    repeat(nodes.fetchSemanticsNodes().size) { nodes[it].assertIsNotDisplayed() }
  }

  @Before
  fun setup() {
    val metrics = rule.activity.resources.displayMetrics
    assumeTrue("a window that docks", LargeScreen.of((metrics.widthPixels / metrics.density).dp, (metrics.heightPixels / metrics.density).dp).wide == WidePlace.DOCK)
    val app = rule.activity.application as LookoutApplication
    app.onboarding.finish()
    runBlocking { app.clusters.addDemo() }
    rule.setContent { LookoutTheme(dark = false) { LookoutApp() } }
    // The failing pod of the demo: its row has Logs.
    waitFor(text(R.string.now_failing_crash))
    rule.onAllNodesWithText(text(R.string.now_logs)).onFirst().performClick()
    waitFor(text(R.string.dock_expand), byDescription = true)
  }

  @Test
  fun theWholeWindowAndBackKeepTheLogsOwnState() {
    // The chip names the errors once the lines are read.
    waitFor("Errors only")
    val errors = rule.onAllNodesWithText("Errors only", substring = true).onFirst()
    errors.performClick()
    errors.assertIsSelected()
    // Docked, Now's row of the failing pod shows above the log; the whole window is the log's alone.
    rule.onAllNodesWithText(text(R.string.now_failing_crash), substring = true).onFirst().assertIsDisplayed()
    rule.onNodeWithContentDescription(text(R.string.dock_expand)).performClick()
    waitFor(text(R.string.dock_restore), byDescription = true)
    notShown(text(R.string.now_failing_crash))
    rule.onAllNodesWithText("Errors only", substring = true).onFirst().assertIsSelected()
    // Back gives the window back to the panes, then closes the dock.
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    waitFor(text(R.string.dock_expand), byDescription = true)
    rule.onAllNodesWithText(text(R.string.now_failing_crash), substring = true).onFirst().assertIsDisplayed()
    rule.onAllNodesWithText("Errors only", substring = true).onFirst().assertIsSelected()
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    gone(text(R.string.dock_close))
  }

  @OptIn(ExperimentalTestApi::class)
  @Test
  fun theStripKeepsThePlaceInTheLines() {
    // At its least height the dock shows a few lines: read back to the oldest, the newer ones are out of sight.
    repeat(4) { rule.onNodeWithContentDescription(text(R.string.dock_handle)).performCustomAccessibilityActionWithLabel(text(R.string.dock_shorter)) }
    waitFor("RUNTIME_EXCEPTION")
    rule.onNodeWithTag(LOG_LINES).performScrollToIndex(7)
    rule.onNodeWithText("Starting gunicorn", substring = true).assertIsDisplayed()
    notShown("RUNTIME_EXCEPTION")
    rule.onNodeWithContentDescription(text(R.string.dock_collapse)).performClick()
    gone(text(R.string.dock_expand))
    rule.onAllNodesWithContentDescription(text(R.string.dock_restore)).onFirst().performClick()
    waitFor(text(R.string.dock_expand), byDescription = true)
    rule.onNodeWithText("Starting gunicorn", substring = true).assertIsDisplayed()
    notShown("RUNTIME_EXCEPTION")
  }

  @Test
  fun aTabGivesTheWindowBackToThePanes() {
    rule.onNodeWithContentDescription(text(R.string.dock_expand)).performClick()
    waitFor(text(R.string.dock_restore), byDescription = true)
    rule.onAllNodes(hasText(text(R.string.tab_events)) and hasClickAction()).onFirst().performClick()
    // Docked again under the panes, which show the tab.
    waitFor(text(R.string.dock_expand), byDescription = true)
    gone(text(R.string.dock_restore))
  }

  @Test
  fun theStripNamesTheLogAndOpensItAgain() {
    rule.onNodeWithContentDescription(text(R.string.dock_collapse)).performClick()
    gone(text(R.string.dock_expand))
    rule.onAllNodesWithContentDescription(text(R.string.dock_restore)).onFirst().performClick()
    waitFor(text(R.string.dock_expand), byDescription = true)
    rule.onNodeWithContentDescription(text(R.string.dock_close)).performClick()
    gone(text(R.string.dock_close))
  }
}
