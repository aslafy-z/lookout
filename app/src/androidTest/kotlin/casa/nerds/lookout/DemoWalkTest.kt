package casa.nerds.lookout

import casa.nerds.lookout.ui.logs.LOG_LINES
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextRange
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

  @Test
  fun aPastedLineIsRewrittenAndItsFilterTakenOut() {
    open("Browse")
    waitFor("Workloads")
    fun written(query: String) = rule.waitUntil(40_000) { rule.onAllNodes(hasSetTextAction() and hasText(query)).fetchSemanticsNodes().isNotEmpty() }
    rule.onNode(hasSetTextAction() and hasText(app.getString(R.string.search_placeholder))).performTextInput("kubectl get pods -n media")
    written("kind:pod ns:media ")
    rule.onNode(hasSetTextAction() and hasText("kind:pod ns:media ")).performTextInputSelection(TextRange("kind:pod ns:me".length))
    waitFor(app.getString(R.string.search_any_namespace))
    rule.onNodeWithText(app.getString(R.string.search_any_namespace)).performClick()
    written("kind:pod ")
  }

  @Test
  fun theTypesFoundStandOverTheObjects() {
    open("Browse")
    waitFor("Workloads")
    rule.onNode(hasSetTextAction() and hasText(app.getString(R.string.search_placeholder))).performTextInput("certificate")
    waitFor("lab-wildcard")
    waitFor("TrustdCertificates")
    // Read after the objects, the types come in over them, in sight.
    waitFor(app.getString(R.string.search_types))
    rule.onNodeWithText("Certificate").performClick()
    rule.waitUntil(40_000) { rule.onAllNodes(hasSetTextAction() and hasText("kind:certificate ")).fetchSemanticsNodes().isNotEmpty() }
    waitFor("lab-wildcard")
  }

  @Test
  fun aTalosTypeSaysHowManyEveryMachineHolds() {
    open("Browse")
    waitFor("Workloads")
    rule.onNode(hasSetTextAction() and hasText(app.getString(R.string.search_placeholder))).performTextInput("is:talos members")
    waitFor("cluster.talos.dev")
    // Each of the six machines lists the six members.
    val count = app.resources.getQuantityString(R.plurals.search_value_objects, 36, 36)
    rule.waitUntil(40_000) { rule.onAllNodes(hasContentDescription(count, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
  }

  /** One page of each integration the demo holds, by what its own code writes there: the YAML tab next to the Overview is laid out too, and holds every field of the object. */
  @Test
  fun thePagesOfIntegrationsScroll() {
    val pages =
      listOf(
        "alerts" to "KubePodCrashLooping",
        "search?q=kind:deploy%20immich" to "immich-server",
        "object/Application.argoproj.io/argocd/media" to "media",
        "object/CephCluster.ceph.rook.io/rook-ceph/rook-ceph" to "osd.0",
        "object/Certificate.cert-manager.io/gateway/lab-wildcard" to app.getString(R.string.stat_to_renewal),
        "object/Cluster.postgresql.cnpg.io/databases/pg-main" to app.getString(R.string.stat_instances_ready),
        "object/HTTPRoute.gateway.networking.k8s.io/home/homepage" to app.getString(R.string.object_endpoints_ready, 1, 1),
        "object/PublishedApp.platform.example.com/media/radarr" to app.getString(R.string.crossplane_revision_follows, "publishedapp-5f1c9d2"),
        "object/Release.helm.sh/home/homepage" to "Rollback to 2",
        "object/Schedule.velero.io/velero/nightly" to app.getString(R.string.stat_velero_next_run),
        "object/VMRule.operator.victoriametrics.com/monitoring/kubernetes-apps" to app.resources.getQuantityString(R.plurals.intg_rules, 3, 3),
        "object/VerticalPodAutoscaler.autoscaling.k8s.io/media/immich-server" to app.getString(R.string.label_updates),
      )
    for ((link, shows) in pages) {
      app.links.send("lookout://$link")
      scrolls(shows)
    }
  }

  /** A Deployment of one pod: its log is the Deployment's, which goes on with the pod after this one. */
  @Test
  fun theLogOfADeploymentOfOnePodIsItsOwn() {
    app.links.send("lookout://object/Deployment.apps/monitoring/grafana")
    waitFor(app.getString(R.string.now_logs))
    waitFor("1 of 1 ready")
    rule.onAllNodesWithText(app.getString(R.string.now_logs)).onFirst().performClick()
    rule.waitUntil(40_000) { rule.onAllNodesWithTag(LOG_LINES).fetchSemanticsNodes().isNotEmpty() }
    waitFor("Deployment · monitoring")
  }

  @Test
  fun theAlertsLeadToTheSilences() {
    app.links.send("lookout://alerts")
    waitFor("KubePodCrashLooping")
    open(app.getString(R.string.silences_title))
    waitFor(app.getString(R.string.silences_none_active))
  }
}
