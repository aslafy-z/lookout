package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.ImeAction
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class InsetFieldTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val field get() = rule.onNode(hasSetTextAction())

  @Test
  fun theActionKeySavesWhatIsTyped() {
    val saved = ArrayList<String>()
    rule.setContent {
      var typed by remember { mutableStateOf("") }
      // As the sheets of Settings do: what is saved is worked out as the sheet is drawn.
      val key = typed.trim()
      fun save() {
        saved += key
      }
      LookoutTheme(dark = false) { InsetField(typed, { typed = it }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), onDone = ::save) }
    }
    field.performTextInput("example.com/pool ")
    rule.waitForIdle()
    field.performImeAction()
    field.performTextInput("s")
    rule.waitForIdle()
    field.performImeAction()
    assertEquals(listOf("example.com/pool", "example.com/pool s"), saved)
  }

  @Test
  fun whatTheScreenSetsReplacesTheText() {
    rule.setContent {
      var typed by remember { mutableStateOf("") }
      LookoutTheme(dark = false) {
        Column {
          InsetField(typed, { typed = it })
          Button(onClick = { typed = "picked" }) { Text("Pick") }
        }
      }
    }
    field.performTextInput("abc")
    rule.onNodeWithText("Pick").performClick()
    field.assert(hasText("picked"))
    field.performTextInput("!")
    field.assert(hasText("picked!"))
  }
}
