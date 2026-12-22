package casa.nerds.lookout

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.components.PullToRead
import casa.nerds.lookout.ui.theme.LookoutTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class PullToReadTest {
  @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

  private var reads = 0
  private lateinit var scope: CoroutineScope

  @Before
  fun show() {
    rule.setContent {
      scope = rememberCoroutineScope()
      LookoutTheme(dark = true) {
        PullToRead({ reads++ }, Modifier.fillMaxSize()) { LazyColumn(Modifier.fillMaxSize().testTag("list")) { items(60) { Text("row $it", Modifier.padding(16.dp)) } } }
      }
    }
  }

  @Test
  fun aFingerPullsAndReadsOnce() {
    rule.onNodeWithTag("list").performTouchInput { swipeDown() }
    rule.waitForIdle()
    assertEquals(1, reads)
  }

  // A scrolling screenshot scrolls up from the top to look for more: the page must say it did not move.
  @Test
  fun aScrollTheSystemAsksForMovesNothingAtTheTop() {
    val scroll = rule.onNodeWithTag("list").fetchSemanticsNode().config[SemanticsActions.ScrollByOffset]
    var moved: Offset? = null
    rule.runOnUiThread { scope.launch { moved = scroll(Offset(0f, -400f)) } }
    rule.waitUntil(5_000) { moved != null }
    assertEquals(0f, moved!!.y, 0f)
    assertEquals(0, reads)
  }
}
