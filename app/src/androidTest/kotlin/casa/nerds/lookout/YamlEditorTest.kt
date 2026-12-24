package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.objects.YamlDraft
import casa.nerds.lookout.ui.objects.YamlEditorWindow
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class YamlEditorTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun theTextKeepsItsRoomUnderATallBanner() {
    val draft = YamlDraft(JsonObject(emptyMap()), (1..60).joinToString("\n") { "key$it: value" })
    rule.setContent {
      LookoutTheme(dark = false) {
        // Taller than any window: many notes, in large text, on a small phone.
        YamlEditorWindow(draft, "Create", "shop", problem = null, hint = null, canReview = true, onClose = {}, onReview = { null }) { Box(Modifier.fillMaxWidth().height(3000.dp)) }
      }
    }
    val text = rule.onNode(hasSetTextAction()).getBoundsInRoot()
    assertTrue("the text shows on ${text.bottom - text.top}", text.bottom - text.top >= 160.dp)
  }
}
