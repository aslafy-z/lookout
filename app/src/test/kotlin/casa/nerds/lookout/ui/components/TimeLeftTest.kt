package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class TimeLeftTest {
  @Test
  fun usesTheLargestUnit() {
    assertEquals("45 s", timeLeft(45))
    assertEquals("1 min", timeLeft(60))
    assertEquals("59 min", timeLeft(3599))
    assertEquals("5 h", timeLeft(5 * 3600 + 120))
    assertEquals("3 d", timeLeft(3 * 86_400 + 5))
  }

  @Test
  fun neverGoesBelowZero() {
    assertEquals("0 s", timeLeft(-12))
  }
}
