package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.kube.QuotaShare
import casa.nerds.lookout.kube.QuotaUse
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.objects.QuotaRow
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The row of a resource a quota caps: what a tap on it tells of who fills it. */
class QuotaRowTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val opened = mutableListOf<NavKey>()

  private fun show(shares: List<QuotaShare>) {
    val quota = QuotaUse("compute", "limits.memory", "13.5Gi", "14Gi", 0.96f, shares)
    rule.setContent { LookoutTheme(dark = true) { Box(Modifier.width(360.dp)) { QuotaRow(quota, named = false, navigate = opened::add) } } }
  }

  /** The one text that holds [text]; the name of a resource has places to break after its dots, so it is looked for by its first word. */
  private fun text(text: String) = rule.onNodeWithText(text, substring = true, useUnmergedTree = true)

  @Test
  fun aTapNamesTheWorkloadsThatFillItAndEachOpens() {
    show(listOf(QuotaShare(WorkloadRef("StatefulSet", "media", "index"), 2, "6Gi"), QuotaShare(WorkloadRef("Deployment", "media", "video"), 1, "4Gi")))
    text("index").assertDoesNotExist()
    text("limits").performClick()
    rule.waitForIdle()
    text("6Gi").assertExists()
    text("2 pods").assertExists()
    text("video").performClick()
    rule.runOnIdle { assertEquals(listOf<NavKey>(ObjectKey("Deployment", "media", "video")), opened) }
    text("limits").performClick()
    rule.waitForIdle()
    text("index").assertDoesNotExist()
  }

  @Test
  fun aClaimOpensAndTellsHowManyPodsUseItWhenThatIsKnown() {
    show(listOf(QuotaShare(WorkloadRef("PersistentVolumeClaim", "media", "old"), 0, "40Gi"), QuotaShare(WorkloadRef("PersistentVolumeClaim", "media", "data"), null, "3Gi")))
    text("limits").performClick()
    rule.waitForIdle()
    text("40Gi · 0 pods").assertExists()
    text("3Gi · PersistentVolumeClaim").assertExists()
    text("old").performClick()
    rule.runOnIdle { assertEquals(listOf<NavKey>(ObjectKey("PersistentVolumeClaim", "media", "old")), opened) }
  }

  @Test
  fun aRowWithNoOneToNameHasNothingToUnfold() {
    show(emptyList())
    rule.onNodeWithContentDescription("Unfold the details", useUnmergedTree = true).assertDoesNotExist()
  }
}
