package casa.nerds.lookout

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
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
    // A fresh install opens on the introduction; these tests are about the app behind it.
    (rule.activity.application as LookoutApplication).onboarding.finish()
    rule.setContent { LookoutTheme(dark = true) { LookoutApp() } }
  }

  // The installed app may already hold an imported cluster, so this only checks the tab.
  @Test
  fun opensOnNow() {
    rule.onAllNodesWithText("Now").onFirst().assertIsSelected()
  }

  @Test
  fun searchIsATab() {
    rule.onNodeWithText("Search").performClick()
    rule.onNodeWithText(rule.activity.getString(R.string.search_placeholder)).assertExists()
  }

  // Whatever the link names, the screens pushed over the tabs give way to it.
  @Test
  fun aLinkClosesSettings() {
    val settings = rule.activity.getString(R.string.settings_title)
    rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription(settings).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithContentDescription(settings).performClick()
    rule.waitUntil(5_000) { rule.onAllNodesWithText(settings).fetchSemanticsNodes().isNotEmpty() }
    (rule.activity.application as LookoutApplication).pendingLink.value = "lookout://object/Pod/default/missing"
    rule.waitUntil(5_000) { rule.onAllNodesWithText(settings).fetchSemanticsNodes().isEmpty() }
  }

  @Test
  fun settingsImportAKubeconfigFromTheClipboard() {
    val kubeconfig =
      """
      apiVersion: v1
      kind: Config
      clusters:
      - name: t
        cluster: {server: "https://127.0.0.1:1"}
      users:
      - name: u
        user: {token: x}
      contexts:
      - name: pasted-test
        context: {cluster: t, user: u}
      current-context: pasted-test
      """.trimIndent()
    rule.runOnUiThread { rule.activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("kubeconfig", kubeconfig)) }
    rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription("Settings").fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithContentDescription("Settings").performClick()
    rule.onNodeWithText("Paste").performClick()
    rule.waitUntil(5_000) { rule.onAllNodesWithText("pasted-test").fetchSemanticsNodes().isNotEmpty() }
  }

  @Test
  fun eventsHaveTheirFilters() {
    rule.onNodeWithText("Events").performClick()
    rule.onNodeWithText("Warnings").assertExists()
    rule.onNodeWithText("Fold repeats").assertExists()
  }
}
