package casa.nerds.lookout

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import casa.nerds.lookout.navigation.Shortcut
import casa.nerds.lookout.navigation.Shortcuts
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class LookoutAppTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
  private val shortcuts = Shortcuts()

  @Before
  fun setup() {
    // A fresh install opens on the introduction; these tests are about the app behind it.
    (rule.activity.application as LookoutApplication).onboarding.finish()
    rule.setContent { LookoutTheme(dark = true) { LookoutApp(shortcuts) } }
  }

  // The installed app may already hold an imported cluster, so this only checks the tab.
  @Test
  fun opensOnNow() {
    rule.onAllNodesWithText("Now").onFirst().assertIsSelected()
  }

  @Test
  fun browseIsATab() {
    rule.onNodeWithText("Browse").performClick()
    rule.onNodeWithText(rule.activity.getString(R.string.search_placeholder)).assertExists()
  }

  @Test
  fun aKeyboardOpensATabAndGoesToItsFilter() {
    val events = hasText(rule.activity.getString(R.string.tab_events)) and isSelected()
    rule.waitUntil(5_000) { rule.runOnUiThread { shortcuts.press(Shortcut.EVENTS) } }
    rule.waitUntil(5_000) { rule.onAllNodes(events).fetchSemanticsNodes().isNotEmpty() }
    rule.waitForIdle()
    rule.runOnUiThread { shortcuts.press(Shortcut.FIND) }
    rule.waitUntil(5_000) { rule.onAllNodes(hasSetTextAction() and isFocused()).fetchSemanticsNodes().isNotEmpty() }
    rule.onNode(events).assertExists()
    rule.runOnUiThread { shortcuts.press(Shortcut.SETTINGS) }
    rule.waitUntil(5_000) { rule.onAllNodesWithText(rule.activity.getString(R.string.settings_title)).fetchSemanticsNodes().isNotEmpty() }
  }

  // Whatever the link names, the screens pushed over the tabs give way to it.
  @Test
  fun aLinkClosesSettings() {
    val settings = rule.activity.getString(R.string.settings_title)
    rule.waitUntil(5_000) { rule.onAllNodesWithContentDescription(settings).fetchSemanticsNodes().isNotEmpty() }
    rule.onNodeWithContentDescription(settings).performClick()
    rule.waitUntil(5_000) { rule.onAllNodesWithText(settings).fetchSemanticsNodes().isNotEmpty() }
    (rule.activity.application as LookoutApplication).links.send("lookout://object/Pod/default/missing")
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
