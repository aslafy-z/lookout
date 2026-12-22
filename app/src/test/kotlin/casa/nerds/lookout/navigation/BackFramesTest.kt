package casa.nerds.lookout.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class BackFramesTest {

  // A 400 px wide page, raised after 20 px, over one that starts 80 px to the side.
  private val box = BackBox(width = 400f, rise = 20f, parallax = 0.2f)

  @Test
  fun atTheStartThePageIsInItsPlace() {
    assertEquals(BackLook(x = 0f, lift = 0f, scrim = 1f), BackFrames.leaving(box, 0f))
    assertEquals(BackLook(x = -80f), BackFrames.under(box, 0f))
  }

  @Test
  fun thePageGoesToTheRight() {
    for (distance in listOf(1f, 100f, 250f, 400f)) assertEquals(distance, BackFrames.leaving(box, distance).x, 0f)
  }

  @Test
  fun fromTheRightEdgeThePageGoesTheSameWayAndLess() {
    assertEquals(100f, BackFrames.distance(100f, fromRight = false), 0f)
    assertEquals(30f, BackFrames.distance(100f, fromRight = true), 1e-4f)
    assertEquals("a finger past where it started moves nothing", 0f, BackFrames.distance(-5f, fromRight = true), 0f)
  }

  @Test
  fun aFingerPastThePaneLeavesItUncovered() {
    assertEquals(BackLook(x = 400f), BackFrames.leaving(box, 900f))
    assertEquals(0f, BackFrames.under(box, 900f).x, 1e-4f)
  }

  @Test
  fun thePageRisesAtOnceAndLandsFlat() {
    assertEquals(0.5f, BackFrames.leaving(box, 10f).lift, 1e-4f)
    assertEquals(1f, BackFrames.leaving(box, 200f).lift, 1e-4f)
    assertEquals("no shadow left along the edge once it is out", 0f, BackFrames.leaving(box, 400f).lift, 1e-4f)
  }

  @Test
  fun thePageUnderComesIntoPlaceAsTheScrimClears() {
    assertEquals(-40f, BackFrames.under(box, 200f).x, 1e-4f)
    assertEquals(0.5f, BackFrames.leaving(box, 200f).scrim, 1e-4f)
  }

  @Test
  fun letGoItGoesOnFromTheFinger() {
    val ending = BackEnding(committed = true, progress = 0.4f, distance = 160f)
    assertEquals(160f, BackFrames.settled(ending, 400f, 0f), 1e-4f)
    assertEquals(400f, BackFrames.settled(ending, 400f, 1f), 1e-4f)
  }

  @Test
  fun takenBackItReturnsToItsPlace() {
    val ending = BackEnding(committed = false, progress = 0.4f, distance = 160f)
    assertEquals(160f, BackFrames.settled(ending, 400f, 0f), 1e-4f)
    assertEquals(0f, BackFrames.settled(ending, 400f, 1f), 1e-4f)
  }

  @Test
  fun aBoxNotMeasuredYetDrawsNothingOdd() {
    val none = BackBox(width = 0f, rise = 20f, parallax = 0.2f)
    assertEquals(0f, BackFrames.leaving(none, 50f).x, 0f)
    assertEquals(0f, BackFrames.under(none, 50f).x, 0f)
  }

  @Test
  fun aSheetNarrowsAndLowersTowardItsBottomEdge() {
    val (across, down) = BackFrames.sheet(1f, width = 480f, height = 240f, across = 48f, down = 24f)
    assertEquals(0.9f, across, 1e-4f)
    assertEquals(0.9f, down, 1e-4f)
    assertEquals(1f to 1f, BackFrames.sheet(0f, 480f, 240f, 48f, 24f))
  }
}
