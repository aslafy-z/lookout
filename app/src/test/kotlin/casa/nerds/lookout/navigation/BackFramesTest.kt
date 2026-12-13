package casa.nerds.lookout.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class BackFramesTest {

  // A 400 x 800 px page, 8 px from the edges, the page under 96 px to the left, down to 90 %.
  private val box = BackBox(width = 400f, height = 800f, edge = 8f, behind = 96f, scale = 0.9f)

  @Test
  fun atTheStartNothingMoves() {
    assertEquals(BackFrame(), BackFrames.leaving(box, 0f, fromRight = false, dy = 0f))
    assertEquals(BackFrames.underAtRest(box), BackFrames.under(box, 0f, 0f))
  }

  @Test
  fun fromTheLeftThePageShrinksToTheRightEdge() {
    val frame = BackFrames.leaving(box, 1f, fromRight = false, dy = 0f)
    assertEquals(0.9f, frame.scale, 1e-4f)
    // Shrunk to 360 px about its centre it stands 20 px from each side; it moves 12 px right, to 8 px from the right edge.
    assertEquals(12f, frame.x, 1e-4f)
    assertEquals(0f, frame.y, 1e-4f)
  }

  @Test
  fun fromTheRightItShrinksInPlace() {
    assertEquals(0f, BackFrames.leaving(box, 1f, fromRight = true, dy = 0f).x, 1e-4f)
  }

  @Test
  fun thePageUnderShrinksWithItFromTheLeft() {
    val frame = BackFrames.under(box, 0.5f, 0f)
    assertEquals(0.95f, frame.scale, 1e-4f)
    assertEquals(-96f, frame.x, 1e-4f)
  }

  @Test
  fun aPageFollowsTheFingerUpOrDownWithinTheEdge() {
    // At 90 % the page has 40 px above and below it; 8 px stay clear: it follows by at most 32 px.
    assertEquals(32f, BackFrames.shift(box, 0.9f, dy = 400f), 1e-4f)
    assertEquals("no further past half the height", 32f, BackFrames.shift(box, 0.9f, dy = 2000f), 1e-4f)
    assertEquals(-32f, BackFrames.shift(box, 0.9f, dy = -400f), 1e-4f)
    // A quarter of the height, decelerated: 1 - (1 - 0.5)^2 = 0.75 of the way.
    assertEquals(24f, BackFrames.shift(box, 0.9f, dy = 200f), 1e-4f)
    assertEquals("a full-size page has nowhere to go", 0f, BackFrames.shift(box, 1f, dy = 400f), 1e-4f)
  }

  @Test
  fun letGoTheLeavingPageSlidesOnAndFades() {
    val from = BackFrames.leaving(box, 1f, fromRight = false, dy = 0f)
    assertEquals(from.copy(alpha = 1f), BackFrames.leavingSettled(box, from, 0f, 0f))
    val end = BackFrames.leavingSettled(box, from, 1f, 1f)
    assertEquals(1f, end.scale, 1e-4f)
    // Its left edge was at 32 px: it ends there plus 96 px.
    assertEquals(128f, end.x, 1e-4f)
    assertEquals(0f, end.alpha, 1e-4f)
    assertEquals("gone in the first fifth of the time", 0f, BackFrames.leavingSettled(box, from, 0.5f, 0.2f).alpha, 1e-4f)
  }

  @Test
  fun letGoThePageUnderTakesItsPlace() {
    val from = BackFrames.under(box, 1f, 200f)
    assertEquals(BackFrame(), BackFrames.underSettled(from, 1f))
  }

  @Test
  fun cornersRoundEarlyAndTheScrimFades() {
    assertEquals(0f, BackFrames.corner(0f, 40f), 1e-4f)
    assertEquals(20f, BackFrames.corner(0.1f, 40f), 1e-4f)
    assertEquals(40f, BackFrames.corner(0.6f, 40f), 1e-4f)
    assertEquals(0.2f, BackFrames.scrim(0.2f, 0f), 1e-4f)
    assertEquals(0f, BackFrames.scrim(0.2f, 1f), 1e-4f)
  }

  @Test
  fun aSheetNarrowsAndLowersTowardItsBottomEdge() {
    val (across, down) = BackFrames.sheet(1f, width = 480f, height = 240f, across = 48f, down = 24f)
    assertEquals(0.9f, across, 1e-4f)
    assertEquals(0.9f, down, 1e-4f)
    assertEquals(1f to 1f, BackFrames.sheet(0f, 480f, 240f, 48f, 24f))
  }
}
