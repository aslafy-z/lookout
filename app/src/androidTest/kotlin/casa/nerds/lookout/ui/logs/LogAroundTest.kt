package casa.nerds.lookout.ui.logs

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Rule
import org.junit.Test

/** From a line the filter left to the lines written around it, and back. */
class LogAroundTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private var filter by mutableStateOf("lost")

  private fun text(id: Int) = rule.activity.getString(id)

  private fun waitFor(line: String) = rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription(line).fetchSemanticsNodes().isNotEmpty() }

  private fun gone(line: String) = rule.waitUntil(15_000) { rule.onAllNodesWithContentDescription(line).fetchSemanticsNodes().isEmpty() }

  @OptIn(ExperimentalTestApi::class)
  @Test
  fun theLinesAroundOneTheFilterLeftAndBack() {
    val lines = List(400) { LogLine(null, if (it % 100 == 50) "leader lost $it" else "tick $it") }
    rule.setContent { LookoutTheme(dark = false) { LogPane(lines, filter, { filter = it }, loading = false, error = null, follow = false, onFollow = null) } }
    waitFor("leader lost 150")
    gone("tick 149")
    rule.onNodeWithContentDescription("leader lost 150").performCustomAccessibilityActionWithLabel(text(R.string.logs_around))
    // Far from the newest line, in the middle of the screen: what came before and after it shows.
    waitFor("tick 149")
    listOf("tick 149", "leader lost 150", "tick 151").forEach { rule.onNodeWithContentDescription(it).assertIsDisplayed() }
    rule.onNodeWithText(text(R.string.logs_around_back)).performClick()
    gone("tick 149")
    rule.onNodeWithContentDescription("leader lost 150").assertIsDisplayed()
  }
}
