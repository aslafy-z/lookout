package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SwitchRowTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val isSwitch = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

  @Test
  fun aTapOnTheTitleOrTheLineTurnsTheSwitch() {
    rule.setContent {
      var on by remember { mutableStateOf(false) }
      LookoutTheme(dark = false) { SwitchRow("Read-only", on, { on = it }, supporting = "Blocks every change") }
    }
    val row = rule.onNode(isToggleable())
    row.assertIsOff()
    rule.onNodeWithText("Read-only").performClick()
    row.assertIsOn()
    rule.onNodeWithText("Blocks every change").performClick()
    row.assertIsOff()
  }

  @Test
  fun theRowIsOneSwitchNamedByItsText() {
    rule.setContent { LookoutTheme(dark = false) { SwitchRow("App lock", true, {}, supporting = "Asks for the screen lock") } }
    rule.onAllNodes(isToggleable()).assertCountEquals(1)
    rule.onNode(isToggleable()).assert(isSwitch).assert(hasText("App lock")).assert(hasText("Asks for the screen lock")).assertIsOn()
  }

  @Test
  fun aDisabledRowDoesNotTurn() {
    var changes = 0
    rule.setContent { LookoutTheme(dark = false) { SwitchRow("Automatic updates", false, { changes++ }, enabled = false) } }
    rule.onNodeWithText("Automatic updates").performClick()
    rule.onNode(isToggleable()).assertIsOff()
    assertEquals(0, changes)
  }

  @Test
  fun aTapOnSelectableDataTurnsTheSwitch() {
    rule.setContent {
      var on by remember { mutableStateOf(false) }
      LookoutTheme(dark = false) { SwitchRow("Loki", on, { on = it }, supportingContent = { Selectable { Text("monitoring/loki:3100") } }) }
    }
    rule.onNodeWithText("monitoring/loki:3100").performClick()
    rule.onNode(isToggleable()).assertIsOn()
  }

  @Test
  fun aRowThatOpensAPageKeepsItsSwitchApart() {
    var opened = 0
    rule.setContent {
      var on by remember { mutableStateOf(true) }
      LookoutTheme(dark = false) { SwitchRow("Argo CD", on, { on = it }, onOpen = { opened++ }, openLabel = "Open Argo CD apps", supportingContent = null) }
    }
    val switch = rule.onNode(isToggleable())
    rule.onNodeWithText("Argo CD").performClick()
    assertEquals(1, opened)
    switch.assertIsOn()
    switch.assert(hasContentDescription("Argo CD")).performClick()
    switch.assertIsOff()
    assertEquals(1, opened)
  }
}
