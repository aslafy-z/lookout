package casa.nerds.lookout.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

class BackFramesTest {

  // A 400 px wide page, raised after 20 px, over one that starts 80 px to the side.
  private val box = BackBox(width = 400f, rise = 20f, parallax = 0.2f)

  @Test
  fun atTheStartThePageIsInItsPlace() {
    assertEquals(BackLook(x = 0f, lift = 0f, scrim = 1f), BackFrames.leaving(box, 0f, fromRight = false))
    assertEquals(BackLook(x = -80f), BackFrames.under(box, 0f, fromRight = false))
  }

  @Test
  fun thePageIsExactlyUnderTheFinger() {
    for (distance in listOf(1f, 100f, 250f, 400f)) assertEquals(distance, BackFrames.leaving(box, distance, fromRight = false).x, 0f)
  }

  @Test
  fun aSwipeFromTheRightIsTheMirror() {
    assertEquals(-100f, BackFrames.leaving(box, 100f, fromRight = true).x, 1e-4f)
    assertEquals(60f, BackFrames.under(box, 100f, fromRight = true).x, 1e-4f)
  }

  @Test
  fun aFingerPastThePaneLeavesItUncovered() {
    assertEquals(BackLook(x = 400f), BackFrames.leaving(box, 900f, fromRight = false))
    assertEquals(0f, BackFrames.under(box, 900f, fromRight = false).x, 1e-4f)
  }

  @Test
  fun thePageRisesAtOnceAndLandsFlat() {
    assertEquals(0.5f, BackFrames.leaving(box, 10f, fromRight = false).lift, 1e-4f)
    assertEquals(1f, BackFrames.leaving(box, 200f, fromRight = false).lift, 1e-4f)
    assertEquals("no shadow left along the edge once it is out", 0f, BackFrames.leaving(box, 400f, fromRight = false).lift, 1e-4f)
  }

  @Test
  fun thePageUnderComesIntoPlaceAsTheScrimClears() {
    assertEquals(-40f, BackFrames.under(box, 200f, fromRight = false).x, 1e-4f)
    assertEquals(0.5f, BackFrames.leaving(box, 200f, fromRight = false).scrim, 1e-4f)
  }

  @Test
  fun letGoItGoesOnFromTheFinger() {
    val ending = BackEnding(committed = true, progress = 0.4f, distance = 160f, fromRight = false)
    assertEquals(160f, BackFrames.settled(ending, 400f, 0f), 1e-4f)
    assertEquals(400f, BackFrames.settled(ending, 400f, 1f), 1e-4f)
  }

  @Test
  fun takenBackItReturnsToItsPlace() {
    val ending = BackEnding(committed = false, progress = 0.4f, distance = 160f, fromRight = false)
    assertEquals(160f, BackFrames.settled(ending, 400f, 0f), 1e-4f)
    assertEquals(0f, BackFrames.settled(ending, 400f, 1f), 1e-4f)
  }

  @Test
  fun aBoxNotMeasuredYetDrawsNothingOdd() {
    val none = BackBox(width = 0f, rise = 20f, parallax = 0.2f)
    assertEquals(0f, BackFrames.leaving(none, 50f, fromRight = false).x, 0f)
    assertEquals(0f, BackFrames.under(none, 50f, fromRight = false).x, 0f)
  }

  @Test
  fun aSheetNarrowsAndLowersTowardItsBottomEdge() {
    val (across, down) = BackFrames.sheet(1f, width = 480f, height = 240f, across = 48f, down = 24f)
    assertEquals(0.9f, across, 1e-4f)
    assertEquals(0.9f, down, 1e-4f)
    assertEquals(1f to 1f, BackFrames.sheet(0f, 480f, 240f, 48f, 24f))
  }
}
