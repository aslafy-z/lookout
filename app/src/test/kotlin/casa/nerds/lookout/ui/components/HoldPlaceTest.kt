package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HoldPlaceTest {

  private val rows = listOf("a", "b", "c", "d", "e")

  @Test
  fun aRowOnScreenThatMovesToTheTopLeavesTheOthersWhereTheyWere() {
    // c, scrolled 10 px past the top, is seen again and goes to the top: d stays at 90 px down.
    val place = holdPlace(rows, listOf("c", "a", "b", "d", "e"), first = 2, firstScroll = 10, visible = listOf("c" to -10, "d" to 90, "e" to 190))
    assertEquals(3 to -90, place)
  }

  @Test
  fun rowsThatCameAboveKeepTheFirstRowOnScreen() {
    assertNull(holdPlace(rows, listOf("x", "a", "b", "c", "d", "e"), first = 2, firstScroll = 10, visible = listOf("c" to -10, "d" to 90)))
  }

  @Test
  fun rowsThatChangedPlacesAboveTheScreenKeepTheFirstRowOnScreen() {
    assertNull(holdPlace(rows, listOf("b", "a", "c", "d", "e"), first = 2, firstScroll = 0, visible = listOf("c" to 0, "d" to 100)))
  }

  @Test
  fun aListAtItsTopKeepsItsFirstRowOnScreen() {
    // d goes above a, out of sight: the rows on screen do not move.
    assertNull(holdPlace(rows, listOf("d", "a", "b", "c", "e"), first = 0, firstScroll = 0, visible = listOf("a" to 0, "b" to 100)))
  }

  @Test
  fun unchangedRowsLeaveTheListAlone() {
    assertNull(holdPlace(rows, rows, first = 2, firstScroll = 10, visible = listOf("c" to -10)))
  }

  @Test
  fun withEveryRowOnScreenMovedTheListKeepsItsIndex() {
    assertEquals(4 to 10, holdPlace(rows, listOf("e", "a", "b", "c", "d"), first = 4, firstScroll = 10, visible = listOf("e" to -10)))
  }
}
