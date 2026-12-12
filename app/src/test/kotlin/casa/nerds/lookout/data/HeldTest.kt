package casa.nerds.lookout.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeldTest {
  @Test
  fun theLeastRecentlyUsedGoesFirst() {
    val held = Held<String, String>(2)
    held.keep("a", "A", 1)
    held.keep("b", "B", 2)
    // Asked for, "a" is the most recent: "b" goes when "c" comes.
    assertEquals("A", held["a"]?.value)
    held.keep("c", "C", 3)
    assertEquals(2, held.size)
    assertNull(held["b"])
    assertEquals(Held.Value("A", 1L), held["a"])
    assertEquals(Held.Value("C", 3L), held["c"])
  }

  @Test
  fun aTakenValueIsForgotten() {
    val held = Held<String, String>(2)
    held.keep("a", "A", 1)
    assertEquals(Held.Value("A", 1L), held.take("a"))
    assertNull(held["a"])
    assertNull(held.take("a"))
  }

  @Test
  fun aNewReadReplacesTheHeldOne() {
    val held = Held<String, String>(2)
    held.keep("a", "A", 1)
    held.keep("a", "A2", 5)
    assertEquals(Held.Value("A2", 5L), held["a"])
    held.clear()
    assertEquals(0, held.size)
  }
}
