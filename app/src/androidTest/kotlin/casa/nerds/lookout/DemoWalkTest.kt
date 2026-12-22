package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The lists of the app over the demo cluster, scrolled: a list whose rows share a key ends the
 * app when they are laid out, which no unit test sees.
 */
class DemoWalkTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val app
    get() = rule.activity.application as LookoutApplication

  private fun waitFor(text: String) = rule.waitUntil(20_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

  /** Scrolls the page a few screens down, [shows] being what tells that its rows are there. */
  private fun scrolls(shows: String) {
    waitFor(shows)
    repeat(4) {
      rule.onAllNodesWithText("Now").onFirst().assertExists()
      rule.onRoot().performTouchInput { swipeUp() }
      rule.waitForIdle()
    }
  }

  @Before
  fun setup() {
    app.onboarding.finish()
    runBlocking { app.clusters.addDemo() }
    rule.setContent { LookoutTheme(dark = true) { LookoutApp() } }
    waitFor("immich-machine-learning")
  }

  @Test
  fun theTabsScroll() {
    scrolls("immich-machine-learning")
    rule.onNodeWithText("Machines").performClick()
    scrolls("worker-1")
    rule.onNodeWithText("Events").performClick()
    scrolls("Fold repeats")
    rule.onNodeWithText("Browse").performClick()
    scrolls("Deployment")
  }

  @Test
  fun thePagesOfIntegrationsScroll() {
    for ((link, shows) in listOf("alerts" to "KubePodCrashLooping", "object/Application.argoproj.io/argocd/media" to "media", "object/CephCluster.ceph.rook.io/rook-ceph/rook-ceph" to "osd.0")) {
      app.links.send("lookout://$link")
      scrolls(shows)
    }
  }
}
