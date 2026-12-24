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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.page.PageModel
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.objects.Link
import casa.nerds.lookout.ui.objects.LinksRow
import casa.nerds.lookout.ui.objects.PageBody
import casa.nerds.lookout.ui.objects.PageHeader
import casa.nerds.lookout.ui.objects.PageTab
import casa.nerds.lookout.ui.theme.LookoutTheme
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
