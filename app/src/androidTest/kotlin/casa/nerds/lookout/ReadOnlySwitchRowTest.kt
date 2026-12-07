package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import casa.nerds.lookout.ui.settings.ReadOnlySwitchRow
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Rule
import org.junit.Test

class ReadOnlySwitchRowTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun aTapOnTheTitleTurnsTheSwitchOnAndOff() {
    rule.setContent {
      var on by remember { mutableStateOf(false) }
      LookoutTheme(dark = false) { ReadOnlySwitchRow(on) { on = it } }
    }
    val title = rule.activity.getString(R.string.cluster_read_only)
    val row = rule.onNode(isToggleable())
    row.assertIsOff()
    rule.onNodeWithText(title).performClick()
    row.assertIsOn()
    rule.onNodeWithText(title).performClick()
    row.assertIsOff()
  }
}
