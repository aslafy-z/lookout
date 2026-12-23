package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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

  private val hasText = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

  private val app
    get() = rule.activity.application as LookoutApplication

  /** Waits until [text] shows, whatever places to break a long name has in it. */
  private fun waitFor(text: String) {
    var seen = emptyList<String>()
    try {
      rule.waitUntil(40_000) {
        seen = rule.onAllNodes(hasText).fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.Text] }.map { it.text.replace("\u200B", "") }
        seen.any { text in it }
      }
    } catch (e: ComposeTimeoutException) {
      throw AssertionError("No \"$text\" among $seen", e)
    }
  }

  /** The tabs come after the page in the tree: a title of the same word is before. */
  private fun open(tab: String) = rule.onAllNodesWithText(tab).onLast().performClick()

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
    open("Machines")
    scrolls("worker-1")
    open("Events")
    scrolls("Fold repeats")
    open("Browse")
    scrolls("Workloads")
  }

  @Test
  fun theArrowOfAMachineSearchesOnItAndBackReturns() {
    open("Browse")
    waitFor("Workloads")
    rule.onNode(hasSetTextAction() and hasText(app.getString(R.string.search_placeholder))).performTextInput("kind:node worker")
    waitFor("worker-1")
    rule.onNodeWithContentDescription(app.getString(R.string.search_narrow_node, "worker-1")).performClick()
    waitFor("on worker-1")
    rule.onNode(hasSetTextAction() and hasText("on:worker-1 ")).assertExists()
    rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
    rule.waitForIdle()
    rule.onNode(hasSetTextAction() and hasText("kind:node worker")).assertExists()
  }

  /** One page of each integration the demo holds, by what only its own code writes there. */
  @Test
  fun thePagesOfIntegrationsScroll() {
    val pages =
      listOf(
        "alerts" to "KubePodCrashLooping",
        "object/Application.argoproj.io/argocd/media" to "media",
        "object/CephCluster.ceph.rook.io/rook-ceph/rook-ceph" to "osd.0",
        "object/Certificate.cert-manager.io/gateway/lab-wildcard" to "letsencrypt",
        "object/Cluster.postgresql.cnpg.io/databases/pg-main" to "pg-main-1",
        "object/HTTPRoute.gateway.networking.k8s.io/home/homepage" to "dash.lab.example.com",
        "object/PublishedApp.platform.example.com/media/radarr" to "publishedapp",
        "object/Release.helm.sh/home/homepage" to "Rollback to 2",
        "object/Schedule.velero.io/velero/nightly" to "databases",
        "object/VMRule.operator.victoriametrics.com/monitoring/kubernetes-apps" to "KubePodCrashLooping",
        "object/VerticalPodAutoscaler.autoscaling.k8s.io/media/immich-server" to "750m",
      )
    for ((link, shows) in pages) {
      app.links.send("lookout://$link")
      scrolls(shows)
    }
  }

  @Test
  fun theAlertsLeadToTheSilences() {
    app.links.send("lookout://alerts")
    waitFor("KubePodCrashLooping")
    open(app.getString(R.string.silences_title))
    waitFor(app.getString(R.string.silences_none_active))
  }
}
