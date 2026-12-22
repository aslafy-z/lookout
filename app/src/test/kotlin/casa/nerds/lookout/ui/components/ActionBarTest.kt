package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ActionBarTest {

  private fun fit(widths: List<Int>, max: Int, seldom: List<Boolean> = widths.map { false }, gap: Int = 10, more: Int = 50) =
    buttonsThatFit(widths, seldom, gap = gap, more = more, max = max).withIndex().filter { it.value }.map { it.index }

  @Test
  fun showsEveryButtonThatFits() {
    assertEquals(listOf(0, 1, 2), fit(listOf(100, 100, 100), max = 320))
    assertEquals(listOf(0), fit(listOf(100), max = 100))
  }

  @Test
  fun aSeldomActionKeepsItsButtonWhileTheRowHasRoom() {
    // A budget's page: Edit, Duplicate and Delete fit, so none goes to the menu.
    assertEquals(listOf(0, 1, 2), fit(listOf(80, 120, 90), max = 379, seldom = listOf(false, true, true)))
  }

  @Test
  fun aFoldedActionIsInTheMenuWhateverTheRoom() {
    fun keeps(max: Int) = buttonsThatFit(listOf(120, 60, 100), listOf(true, false, true), gap = 10, more = 50, max = max, folded = listOf(true, false, false))
    assertEquals(listOf(false, true, true), keeps(1000))
    // The menu is there for it, so the others leave it its room: 60 + 100 and a gap fit in 200, not next to the menu.
    assertEquals(listOf(false, true, false), keeps(200))
  }

  @Test
  fun keepsRoomForTheMenuWhenSomeDoNotFit() {
    // Three fit on their own, but not next to the menu the fourth needs.
    assertEquals(listOf(0, 1), fit(listOf(100, 100, 100, 100), max = 330))
    assertEquals(listOf(0, 1, 2), fit(listOf(100, 100, 100, 100), max = 380))
  }

  @Test
  fun leavesOnlyTheMenuWhenNoButtonFits() {
    assertEquals(emptyList<Int>(), fit(listOf(300, 100), max = 320))
  }

  @Test
  fun foldsFromTheEndOfTheRow() {
    // The order of actions holds: a later, narrower button never stays while a wide one before it goes.
    assertEquals(listOf(0), fit(listOf(100, 300, 50), max = 400))
  }

  @Test
  fun foldsSeldomActionsFirstFromTheEnd() {
    // Logs, Shell, Forward port (seldom), Edit, Debug shell (seldom), Delete pod: Debug shell goes first, then Forward port.
    val widths = listOf(70, 70, 120, 60, 110, 100)
    val seldom = listOf(false, false, true, false, true, false)
    assertEquals(listOf(0, 1, 2, 3, 5), fit(widths, max = 540, seldom = seldom))
    assertEquals(listOf(0, 1, 3, 5), fit(widths, max = 420, seldom = seldom))
    // Then the others, from the end: the removal, then Edit; Logs goes last.
    assertEquals(listOf(0, 1, 3), fit(widths, max = 300, seldom = seldom))
    assertEquals(listOf(0), fit(widths, max = 140, seldom = seldom))
  }
}
