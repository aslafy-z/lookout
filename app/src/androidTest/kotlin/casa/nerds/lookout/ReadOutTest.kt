package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import casa.nerds.lookout.ui.components.AnswerError
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** What a screen reader is told of what comes on a page and of its rows. */
class ReadOutTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private fun region(text: String) = rule.onNodeWithText(text).fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion)

  @Test
  fun wordsAreMarkedOnceTheReaderKnowsThePartTheyStandIn() {
    var said by mutableStateOf("Refused")
    rule.mainClock.autoAdvance = false
    rule.setContent { LookoutTheme(dark = true) { AnswerError(said) } }
    assertNull(region("Refused"))
    rule.mainClock.advanceTimeBy(400)
    assertEquals(LiveRegionMode.Assertive, region("Refused"))
    rule.runOnUiThread { said = "Not found" }
    rule.mainClock.advanceTimeBy(100)
    assertNull("the new words are a change of their own", region("Not found"))
    rule.mainClock.advanceTimeBy(400)
    assertEquals(LiveRegionMode.Assertive, region("Not found"))
  }

  @Test
  fun aRowThatOpensNothingIsReadAsText() {
    rule.setContent {
      LookoutTheme(dark = true) {
        ListRow(onClick = {}, enabled = false) {
          Text("http")
          Text("8080")
        }
      }
    }
    val row = rule.onNodeWithText("http").fetchSemanticsNode().config
    assertEquals(listOf("http", "8080"), row[SemanticsProperties.Text].map { it.text })
    assertNull(row.getOrNull(SemanticsProperties.Disabled))
    assertNull(row.getOrNull(SemanticsActions.OnClick))
  }

  @Test
  fun theRowWhosePageShowsBesideIsSaid() {
    rule.setContent { LookoutTheme(dark = true) { ListRow(onClick = {}, selected = true) { Text("web") } } }
    rule.onNodeWithText("web").assertIsSelected()
  }
}
