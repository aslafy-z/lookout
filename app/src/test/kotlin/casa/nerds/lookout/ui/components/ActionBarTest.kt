package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionBarTest {

  @Test
  fun showsEveryButtonThatFits() {
    assertEquals(3, buttonsThatFit(listOf(100, 100, 100), gap = 10, more = 50, max = 320))
    assertEquals(1, buttonsThatFit(listOf(100), gap = 10, more = 50, max = 100))
  }

  @Test
  fun keepsRoomForTheMenuWhenSomeDoNotFit() {
    // Three fit on their own, but not next to the menu the fourth needs.
    assertEquals(2, buttonsThatFit(listOf(100, 100, 100, 100), gap = 10, more = 50, max = 330))
    assertEquals(3, buttonsThatFit(listOf(100, 100, 100, 100), gap = 10, more = 50, max = 380))
  }

  @Test
  fun leavesOnlyTheMenuWhenNoButtonFits() {
    assertEquals(0, buttonsThatFit(listOf(300, 100), gap = 10, more = 50, max = 320))
  }

  @Test
  fun stopsAtTheFirstButtonThatDoesNotFit() {
    // The order of actions holds: a later, narrower button never jumps ahead of a wide one.
    assertEquals(1, buttonsThatFit(listOf(100, 300, 50), gap = 10, more = 50, max = 400))
  }
}
