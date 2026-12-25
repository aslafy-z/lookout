package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.orbit.MachineLine
import casa.nerds.lookout.ui.orbit.Why
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MachineLineTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun whatIsSaidOfAMachineGoesUnderANameThatFillsTheLine() {
    val long = "gke-prod-pool-1-3f2a9c-x7k2"
    rule.setContent {
      LookoutTheme(dark = false) {
        Column(Modifier.width(360.dp)) {
          MachineLine(long, Health.FAIL, Why("Not ready for 12 min, 14 pods", failing = true), selected = false) {}
          MachineLine("cp-1", Health.WARN, Why("Cordoned"), selected = false) {}
        }
      }
    }
    fun bounds(text: String) = rule.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
    val (name, why) = bounds(long) to bounds("Not ready for 12 min, 14 pods")
    assertTrue("the reason at ${why.top} is under the name that ends at ${name.bottom}", why.top >= name.bottom)
    val (short, cordoned) = bounds("cp-1") to bounds("Cordoned")
    assertTrue("both on one line", cordoned.top < short.bottom && cordoned.left > short.right)
  }
}
