package casa.nerds.lookout.ui.now

import org.junit.Assert.assertEquals
import org.junit.Test

class PinChipsTest {

  @Test
  fun chipsWrapAtTheEdge() {
    assertEquals(listOf(3, 1), lines(listOf(30, 30, 24, 10), width = 100, gap = 8))
    assertEquals("one wider than the page has a line of its own", listOf(1, 1), lines(listOf(100, 20), width = 100, gap = 8))
    assertEquals(emptyList<Int>(), lines(emptyList(), 100, 8))
  }

  @Test
  fun twoLinesShowAndTheRestIsCounted() {
    val six = List(6) { 40 }
    assertEquals("two a line, and all four fit", 4, fitting(six.take(4), width = 100, gap = 8, more = 20, most = 2))
    // The last line keeps room for the chip that counts the others.
    assertEquals(3, fitting(six, width = 100, gap = 8, more = 20, most = 2))
    assertEquals(4, fitting(six, width = 116, gap = 8, more = 20, most = 2))
    assertEquals("only wide ones", 1, fitting(listOf(100, 100, 100), width = 100, gap = 8, more = 20, most = 2))
  }
}
