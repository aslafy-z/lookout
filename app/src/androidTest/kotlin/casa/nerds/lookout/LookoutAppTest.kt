package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class LookoutAppTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  @Before
  fun setup() {
    rule.setContent { LookoutTheme { LookoutApp() } }
  }

  @Test
  fun opensOnNow() {
    rule.onNodeWithText("What needs you across the current cluster.").assertExists()
  }

  @Test
  fun tabSwitchShowsThatTab() {
    rule.onNodeWithText("Events").performClick()
    rule.onNodeWithText("Kubernetes, Talos, GitOps and alert events in one stream.").assertExists()
  }

  @Test
  fun eachTabSwitchReplacesTheScreen() {
    rule.onNodeWithText("Fleet").performClick()
    rule.onNodeWithText("Clusters and the sources they come from.").assertExists()
    rule.onNodeWithText("Orbit").performClick()
    rule.onNodeWithText("Machines, sites and their pods.").assertExists()
  }
}
