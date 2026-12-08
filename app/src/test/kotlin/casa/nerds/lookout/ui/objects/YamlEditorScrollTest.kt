package casa.nerds.lookout.ui.objects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
