package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import casa.nerds.lookout.ui.shell.TerminalKeysRow
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** What a screen reader gets of the keys above the keyboard, where a touch reads colors and corners. */
class TerminalKeysRowTest {
  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private var ctrl by mutableStateOf(false)
  private val sent = mutableListOf<String>()

  @Before
  fun show() {
    rule.setContent { LookoutTheme(dark = true) { TerminalKeysRow(ctrl, onCtrl = { ctrl = !ctrl }, onSend = { sent += it }, onCursor = {}, onPaste = {}) } }
  }

  @Test
  fun ctrlSaysWhetherItIsArmed() {
    rule.onNodeWithContentDescription("Ctrl").assertIsOff().performSemanticsAction(SemanticsActions.OnClick)
    rule.onNodeWithContentDescription("Ctrl").assertIsOn()
  }

  @Test
  fun aLongPressIsAnActionNamedAfterWhatItSends() {
    for ((key, held, what) in listOf(Triple("|", "&", "&"), Triple("Tab", "Shift+Tab", "\u001b[Z"))) {
      val node = rule.onNodeWithContentDescription(key)
      assertEquals(held, node.fetchSemanticsNode().config[SemanticsActions.OnLongClick].label)
      node.performSemanticsAction(SemanticsActions.OnLongClick)
      assertEquals(what, sent.last())
    }
    rule.onNodeWithContentDescription("Esc").assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnLongClick))
  }

  @Test
  fun aKeyIsOneStopItsCornerIsNoneOfItsOwn() {
    rule.onAllNodesWithText("&").assertCountEquals(0)
    rule.onAllNodesWithText("|").assertCountEquals(0)
  }
}
