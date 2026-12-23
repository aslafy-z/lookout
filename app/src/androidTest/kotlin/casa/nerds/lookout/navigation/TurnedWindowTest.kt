package casa.nerds.lookout.navigation

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A tablet turned, from a window where a log docks to one where it stands beside the list, and back. */
class TurnedWindowTest {

  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private val upright = LargeScreen.of(800.dp, 1280.dp)
  private val flat = LargeScreen.of(1280.dp, 800.dp)
  private var screen by mutableStateOf(upright)
  private val log = LogsKey("shop", "web-0")
  private var attached = 0
  private var logs = 0

  /** Counts how often the layout it is on is attached: once more each time the page moves. */
  private inner class Attached : ModifierNodeElement<Modifier.Node>() {
    override fun create() = object : Modifier.Node() {
      override fun onAttach() {
        attached++
      }
    }

    override fun update(node: Modifier.Node) = Unit

    override fun equals(other: Any?) = other is Attached

    override fun hashCode() = 1
  }

  private fun show(vararg keys: NavKey) {
    val stack = mutableStateListOf(*keys)
    val state = PaneState()
    val none = {}
    rule.setContent {
      LookoutTheme(dark = false) {
        val strategy = remember(screen) { LargeScreenSceneStrategy(screen, state, false, DockControls(false, none, none, none, none), popIfTop = {}) {} }
        val entries =
          rememberDecoratedNavEntries(stack, emptyList()) { key ->
            LargeScreenSceneStrategy.withPane(
              key,
              NavEntry(key) {
                if (key == Tabs) Box(Modifier.fillMaxSize().then(Attached()))
                if (key == log) remember { ++logs }.let { Text("log $it") }
              },
            )
          }
        PageDisplay(entries, strategy, onBack = {})
      }
    }
    rule.waitForIdle()
  }

  private fun turn() {
    screen = if (screen == upright) flat else upright
    rule.waitForIdle()
  }

  @Test
  fun theListStaysWhereItIs() {
    show(Tabs, ObjectKey("Deployment", "shop", "web"))
    repeat(2) { turn() }
    assertEquals(1, attached)
  }

  @Test
  fun aLogChangesPaneAndKeepsItsState() {
    show(Tabs, log)
    assertEquals(WidePlace.DOCK, screen.wide)
    repeat(2) {
      turn()
      rule.onNodeWithText("log 1").assertIsDisplayed()
    }
    assertEquals(1, attached)
  }
}
