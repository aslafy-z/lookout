package casa.nerds.lookout.ui.objects

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YamlEditorScrollTest {

  @Test
  fun aCursorInViewMovesNothing() {
    assertNull(scrollToShow(top = 100f, bottom = 120f, scroll = 50, viewport = 500))
    assertNull(scrollToShow(top = 50f, bottom = 550f, scroll = 50, viewport = 500))
  }

  @Test
  fun aCursorTheKeyboardHidBelowIsScrolledUpToTheBottomEdge() {
    // The editor shrank from 1600 to 800 pixels under a cursor at 1200.
    assertEquals(420, scrollToShow(top = 1200f, bottom = 1220f, scroll = 0, viewport = 800))
    assertEquals(421, scrollToShow(top = 1200f, bottom = 1220.5f, scroll = 0, viewport = 800))
  }

  @Test
  fun aCursorAboveIsScrolledDownToTheTopEdge() {
    assertEquals(300, scrollToShow(top = 300f, bottom = 320f, scroll = 400, viewport = 800))
  }

  @Test
  fun aLineCutByAnEdgeDoesNotShow() {
    assertTrue(shows(top = 50f, bottom = 70f, scroll = 50, viewport = 500))
    assertFalse(shows(top = 49f, bottom = 69f, scroll = 50, viewport = 500))
    assertFalse(shows(top = 540f, bottom = 560f, scroll = 50, viewport = 500))
  }

  @Test
  fun onceAPersonScrollsTheFieldsRequestsMoveNothing() {
    val follow = CursorFollow()
    val value = TextFieldValue("a: 1\nb: 2", TextRange(3))
    follow.put(value)
    assertEquals(-300f, follow.calculateScrollDistance(offset = -300f, size = 20f, containerSize = 500f), 0f)
    follow.scrolled()
    follow.put(value)
    assertEquals(0f, follow.calculateScrollDistance(offset = -300f, size = 20f, containerSize = 500f), 0f)
  }

  @Test
  fun aCursorMovedOrALetterTypedAfterAScrollIsFollowedAgain() {
    val follow = CursorFollow()
    val value = TextFieldValue("a: 1\nb: 2", TextRange(3))
    follow.put(value)
    follow.scrolled()
    follow.put(value.copy(selection = TextRange(6)))
    assertTrue(follow.on)
    follow.scrolled()
    follow.put(TextFieldValue("a: 1\nbc: 2", TextRange(6)))
    assertTrue(follow.on)
  }

  @Test
  fun goingToTheLineOfTheCursorStillAsksForIt() {
    val draft = YamlDraft(buildJsonObject {}, "a: 1\nb: 2")
    draft.goTo(2)
    val first = draft.jump
    draft.goTo(2)
    assertEquals(TextRange(5), draft.value.selection)
    assertEquals(first + 1, draft.jump)
  }
}
