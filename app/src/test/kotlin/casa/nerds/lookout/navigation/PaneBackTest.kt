package casa.nerds.lookout.navigation

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.navigationevent.NavigationEvent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaneBackTest {

  private val pane = PaneBack(BackGesture())

  @Test
  fun theScreenLeftStaysOutUntilThePanesShowTheNextOne() = runBlocking {
    pane.from = "job on top"
    pane.gesture.ending = BackEnding(committed = true, progress = 0.4f, distance = 100f)
    pane.settle.snapTo(1f)
    // The back stack changed, the panes are still composed for the screen left: it is drawn out of the pane, not back in it.
    assertTrue(pane.active("job on top"))
    assertEquals(400f, pane.look(Density(1f), Size(400f, 800f), leaving = true)!!.x, 1e-4f)
    assertEquals(0f, pane.look(Density(1f), Size(400f, 800f), leaving = false)!!.x, 1e-4f)
    // Composed for the screen under, they are at rest at once.
    assertFalse(pane.active("cron job on top"))
  }

  @Test
  fun aKeyRightAfterTheFingerIsABackOfItsOwn() {
    val gesture = BackGesture()
    gesture.track(event(x = 0f, progress = 0f), width = 390f)
    gesture.track(event(x = 120f, progress = 0.3f), width = 390f)
    assertTrue(gesture.moved)
    gesture.completed()
    assertEquals(BackEnding(committed = true, progress = 0.3f, distance = 120f), gesture.ending)
    assertFalse(gesture.moved)
    assertEquals(null, gesture.startX)
  }

  @Test
  fun aSwipeFromTheRightEdgeMovesThePageLessThanTheFinger() {
    val gesture = BackGesture()
    gesture.track(event(x = 390f, progress = 0f, edge = NavigationEvent.EDGE_RIGHT), width = 390f)
    assertEquals(27f, gesture.distance(event(x = 300f, progress = 0.2f, edge = NavigationEvent.EDGE_RIGHT)), 1e-4f)
    assertEquals("a finger past where it started moves nothing", 0f, gesture.distance(event(x = 395f, progress = 0f, edge = NavigationEvent.EDGE_RIGHT)), 0f)
  }

  @Test
  fun aSwipeFirstReadOnItsWayCameFromTheEdge() {
    val left = BackGesture()
    left.track(event(x = 80f, progress = 0.2f), width = 390f)
    assertEquals(120f, left.distance(event(x = 120f, progress = 0.3f)), 1e-4f)
    val right = BackGesture()
    right.track(event(x = 300f, progress = 0.2f, edge = NavigationEvent.EDGE_RIGHT), width = 390f)
    assertEquals(36f, right.distance(event(x = 270f, progress = 0.3f, edge = NavigationEvent.EDGE_RIGHT)), 1e-4f)
  }

  private fun event(x: Float, progress: Float, edge: Int = NavigationEvent.EDGE_LEFT) = NavigationEvent(swipeEdge = edge, progress = progress, touchX = x, touchY = 0f)

  @Test
  fun withoutAGestureThePanesAreAtRest() {
    pane.from = "job on top"
    assertFalse(pane.active("job on top"))
  }
}
