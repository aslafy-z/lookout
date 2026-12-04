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
    rule.onNodeWithText("Import a kubeconfig in Fleet. Lookout then opens on what needs you in that cluster.").assertExists()
  }

  @Test
  fun fleetOffersAnImport() {
    rule.onNodeWithText("Fleet").performClick()
    rule.onNodeWithText("Import kubeconfig").assertExists()
  }

  @Test
  fun eventsHaveTheirFilters() {
    rule.onNodeWithText("Events").performClick()
    rule.onNodeWithText("Warnings").assertExists()
    rule.onNodeWithText("Fold repeats").assertExists()
  }
}
