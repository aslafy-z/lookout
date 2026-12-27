package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.page.PageModel
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.objects.Events
import casa.nerds.lookout.ui.objects.Link
import casa.nerds.lookout.ui.objects.LinksRow
import casa.nerds.lookout.ui.objects.PageBody
import casa.nerds.lookout.ui.objects.PageHeader
import casa.nerds.lookout.ui.objects.PageTab
import casa.nerds.lookout.ui.objects.ValueRows
import casa.nerds.lookout.ui.theme.LookoutTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What of an object's page stands on every tab, and what only its Overview says. */
class ObjectPageTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private fun show(name: String = "pg-main-1", links: List<Link> = listOf(Link(raw("cluster"), "pg-main", ObjectKey("Cluster", "databases", "pg-main")))) =
    rule.setContent {
      LookoutTheme(dark = true) {
        var tab by remember { mutableStateOf(PageTab.OVERVIEW) }
        Column(Modifier.width(360.dp)) {
          PageHeader(name, "PersistentVolumeClaim · databases", emptyList(), onBack = {}, health = PageHealth.FAIL)
          PageBody(
            PageModel(title = name, subtitle = "", copies = emptyList(), headline = raw("Bound"), problem = raw("NearlyFull"), health = PageHealth.FAIL, yaml = "kind: PersistentVolumeClaim\n"),
            tab,
            { tab = it },
            links = { LinksRow(links, navigate = {}) },
            state = { Text("KubePersistentVolumeFillingUp") },
          )
        }
      }
    }

  @Test
  fun theLinksAndTheGlyphStayOnEveryTabAndTheStateIsInTheOverview() {
    show()
    val tabs = rule.onNodeWithText("YAML").getUnclippedBoundsInRoot()
    assertTrue("the links over the tabs", rule.onNodeWithText("pg-main").getUnclippedBoundsInRoot().bottom <= tabs.top)
    for (words in listOf("Bound", "NearlyFull", "KubePersistentVolumeFillingUp")) assertTrue("$words under the tabs", rule.onNodeWithText(words).getUnclippedBoundsInRoot().top >= tabs.bottom)

    rule.onNodeWithText("YAML").performClick()
    rule.waitForIdle()
    rule.onNodeWithText("pg-main").assertIsDisplayed()
    rule.onNodeWithContentDescription("Failing").assertIsDisplayed()
    for (words in listOf("Bound", "NearlyFull", "KubePersistentVolumeFillingUp")) rule.onNodeWithText(words).assertIsNotDisplayed()
  }

  @Test
  fun aKubeconfigInASecretIsAddedFromItsRow() {
    val app = rule.activity.applicationContext as LookoutApplication
    val kubeconfig = "kind: Config\nclusters:\n- name: edge\ncontexts:\n- name: edge-admin@edge\n"
    rule.setContent {
      LookoutTheme(dark = true) {
        Column(Modifier.width(360.dp)) { ValueRows(listOf(KeyValue("value", kubeconfig, hidden = true), KeyValue("password", "hunter2", hidden = true), KeyValue("shown", kubeconfig)), "keys") }
      }
    }
    rule.onAllNodesWithText("Add to Lookout").assertCountEquals(1)
    try {
      rule.onNodeWithContentDescription("Add to Lookout value").performClick()
      rule.waitForIdle()
      assertEquals(kubeconfig, app.intake.pending.value?.text)
    } finally {
      app.intake.pending.value = null
    }
  }

  private fun event(reason: String, message: String, name: String, kind: String = "Pod", seconds: Long = 0) =
    EventRow("$kind/$name|$reason", reason, message, isWarning = false, kind, name, "shop", occurrences = 1, firstSeen = null, lastSeen = Instant.now().minusSeconds(60 + seconds))

  @Test
  fun theSameWordsOfManyPodsAreOneEventAndARowOpensItsPod() {
    val opened = mutableListOf<NavKey>()
    val events =
      listOf(event("Unhealthy", "Readiness probe failed", "web-5")) +
        (1..3).map { event("Started", "Started container app", "web-$it", seconds = it.toLong()) } +
        event("ScalingReplicaSet", "Scaled up replica set web", "web", kind = "Deployment", seconds = 9)
    rule.setContent {
      LookoutTheme(dark = true) { Column(Modifier.width(360.dp)) { Events(events, of = "web", navigate = { opened += it }) } }
    }
    rule.onAllNodesWithText("Started container app").assertCountEquals(1)
    rule.onNodeWithText("web-2").assertDoesNotExist()
    rule.onNodeWithText("Pod · 3 objects").performClick()
    rule.waitForIdle()
    rule.onNodeWithText("web-2").performClick()
    rule.onNodeWithText("pod/web-5").performClick()
    // The event about the object of the page opens nothing.
    rule.onNodeWithText("Scaled up replica set web").performClick()
    rule.waitForIdle()
    assertEquals(listOf(ObjectKey("Pod", "shop", "web-2"), ObjectKey("Pod", "shop", "web-5")), opened)
  }

  @Test
  fun withoutALinkTheTabsFollowTheName() {
    show(links = emptyList())
    val gap = rule.onNodeWithText("YAML").getUnclippedBoundsInRoot().top - rule.onNodeWithText("PersistentVolumeClaim · databases").getUnclippedBoundsInRoot().bottom
    assertTrue("no room kept for links: $gap", gap < 24.dp)
  }

  @Test
  fun aLongNameIsCutBeforeTheGlyph() {
    show(name = "kube-prometheus-stack-prometheus-node-exporter-7d9f8c6b5-x2k4p")
    rule.onNodeWithContentDescription("Failing").assertIsDisplayed()
    assertTrue("inside the page", rule.onNodeWithContentDescription("Failing").getUnclippedBoundsInRoot().right <= 360.dp)
  }
}
