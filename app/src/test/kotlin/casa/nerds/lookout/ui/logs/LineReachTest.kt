package casa.nerds.lookout.ui.logs

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LineReachTest {
  @Test
  fun startsAtTheStartOfTheLines() {
    val reach = LineReach()
    assertEquals(0f, reach.offset)
    assertEquals(0f, reach.reach)
  }

  @Test
  fun reachesAsFarAsTheWidestLineSeen() {
    val reach = LineReach()
    reach.seen(300f)
    reach.seen(120f)
    reach.seen(-40f)
    assertEquals(300f, reach.reach)
  }

  @Test
  fun aDragToTheLeftShowsTheEndOfTheLinesWithinReach() {
    val reach = LineReach()
    reach.seen(300f)
    // A finger moving left sends a negative delta, which moves the lines on.
    assertEquals(-100f, reach.scrollBy(-100f))
    assertEquals(100f, reach.offset)
    // Past the widest line, only what is left is taken.
    assertEquals(-200f, reach.scrollBy(-500f))
    assertEquals(300f, reach.offset)
    assertEquals(0f, reach.scrollBy(-10f))
  }

  @Test
  fun aDragToTheRightStopsAtTheStart() {
    val reach = LineReach()
    reach.seen(300f)
    reach.scrollBy(-120f)
    assertEquals(120f, reach.scrollBy(400f))
    assertEquals(0f, reach.offset)
    assertEquals(0f, reach.scrollBy(10f))
  }

  @Test
  fun linesThatFitDoNotScroll() {
    val reach = LineReach()
    reach.seen(0f)
    assertEquals(0f, reach.scrollBy(-50f))
    assertEquals(0f, reach.offset)
  }

  @Test
  fun aResetGoesBackToTheStartAndAsksTheLinesAgain() {
    val reach = LineReach()
    reach.seen(300f)
    reach.scrollBy(-200f)
    val before = reach.generation
    reach.reset()
    assertEquals(0f, reach.offset)
    assertEquals(0f, reach.reach)
    // Rows measure again when the generation changes, so the reach is learnt from the lines now shown.
    assertNotEquals(before, reach.generation)
  }

  @Test
  fun theMessageTakesWhatTheColumnsLeave() {
    // 16 dp before the time, 12 dp after each column, no room at the end: the text runs to the edge.
    assertEquals(412.dp - 16.dp - 56.dp - 12.dp - 96.dp - 12.dp, messageWidth(412.dp, time = 56.dp, tag = 96.dp))
    assertEquals(412.dp - 16.dp - 56.dp - 12.dp, messageWidth(412.dp, time = 56.dp, tag = null))
    assertEquals(412.dp - 16.dp, messageWidth(412.dp, time = null, tag = null))
    assertEquals(0.dp, messageWidth(100.dp, time = 56.dp, tag = 96.dp))
  }

  @Test
  fun aLineRunsPastItsColumnWhenItsTextIsWiderThanTheColumn() {
    val line = LogLine("06:01:02", "x".repeat(20))
    assertFalse(runsPast(line, charPx = 10f, widthPx = 200f))
    assertTrue(runsPast(line, charPx = 10f, widthPx = 199f))
  }

  @Test
  fun aLevelCountsTowardsTheLine() {
    // The level takes its five letters and a space's room before the message.
    val leveled = LogLine("06:01:02", "x".repeat(20), level = "warning")
    assertTrue(runsPast(leveled, charPx = 10f, widthPx = 250f))
    assertFalse(runsPast(leveled, charPx = 10f, widthPx = 260f))
    // In a column of its own, the level is already out of the width.
    assertFalse(runsPast(leveled, charPx = 10f, widthPx = 200f, levelApart = true))
    assertTrue(runsPast(leveled, charPx = 10f, widthPx = 199f, levelApart = true))
  }

  @Test
  fun theColumnsStayWhileTheMessageKeepsEnoughCharacters() {
    assertTrue(pinsColumns(messagePx = 240f, charPx = 10f))
    assertFalse(pinsColumns(messagePx = 239f, charPx = 10f))
    // At twice the font, the same room holds half the characters.
    assertFalse(pinsColumns(messagePx = 240f, charPx = 20f))
    assertFalse(pinsColumns(messagePx = 240f, charPx = 0f))
  }
}
