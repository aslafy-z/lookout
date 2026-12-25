package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.page.PageProblem
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Rule
import org.junit.Test

/** A card of the cluster's words offers the whole of them only when it cuts them. */
class ExcerptTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val sentence = "the driver does not attach the volume while the machine that used it last gives no answer, and asks for a detach by hand. "

  private fun show(said: String) = rule.setContent { LookoutTheme(dark = true) { NoticeView(PageProblem.card(raw("Not ready"), raw(said), PageHealth.FAIL)!!, Modifier.width(360.dp)) } }

  private fun assertShown(text: String, times: Int) {
    rule.onAllNodesWithText(text, useUnmergedTree = true).assertCountEquals(times)
  }

  @Test
  fun wordsThatFitAreSaidOnce() {
    show(sentence.trim())
    assertShown(sentence.trim(), 1)
    assertShown("Technical details", 0)
  }

  @Test
  fun wordsThatAreCutOpenInPlace() {
    val long = sentence.repeat(6).trim()
    show(long)
    assertShown(long, 1)
    rule.onAllNodesWithText("Technical details", useUnmergedTree = true)[0].performClick()
    assertShown(long, 1)
  }
}
