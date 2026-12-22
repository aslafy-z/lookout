package casa.nerds.lookout.ui.components

import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.integrations.Point
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartCursorTest {

  private val t0 = Instant.parse("2026-12-10T12:00:00Z")
  private val points = listOf(0L, 60L, 120L, 3000L).map { Point(t0.plusSeconds(it), it.toDouble()) }

  @Test
  fun theNearestPointIsReadOnlyWithinReach() {
    val reach = Duration.ofSeconds(90)
    assertEquals(60.0, points.nearest(t0.plusSeconds(70), reach)!!.value, 0.0)
    // In a gap of the series nothing stands near: no point is told as the value there.
    assertNull(points.nearest(t0.plusSeconds(1500), reach))
    assertEquals(3000.0, points.nearest(t0.plusSeconds(2950), reach)!!.value, 0.0)
    assertNull(emptyList<Point>().nearest(t0, reach))
  }

  @Test
  fun theReachIsOneAndAHalfStepsOfTheWindow() {
    assertEquals(Duration.ofSeconds(90), MetricWindow.HOUR.reach())
    assertEquals(Duration.ofMillis(22_500), MetricWindow.MINUTES_5.reach())
  }

  @Test
  fun aCursorOutsideTheWindowIsNotRead() {
    val now = t0
    assertTrue(MetricWindow.HOUR.holds(now.minusSeconds(600), now))
    assertEquals(false, MetricWindow.HOUR.holds(now.minusSeconds(7200), now))
    val past = MetricWindow(Duration.ofMinutes(30), now.minusSeconds(3600))
    assertTrue(past.holds(now.minusSeconds(4000), now))
    assertEquals(false, past.holds(now.minusSeconds(600), now))
  }

  @Test
  fun aGestureCancelledMidScrubTakesItsCursorBack() = runTest {
    var cursor: Float? = null
    var selected: Pair<Float?, Float?>? = null
    val touch = ChartTouch(onScrub = { cursor = it }, onSelect = { a, b -> selected = a to b })
    val started = CompletableDeferred<Unit>()
    val gesture = launch {
      touch.during {
        touch.scrub(42f)
        started.complete(Unit)
        awaitCancellation()
      }
    }
    started.await()
    assertEquals(42f, cursor)
    // A refresh recomposes the chart and its gesture is cancelled while the finger is down.
    gesture.cancel()
    gesture.join()
    assertNull(cursor)
    // It never selected, so it leaves the selection alone.
    assertNull(selected)
  }

  @Test
  fun aGestureCancelledMidSelectionTakesItsBandBack() = runTest {
    var selected: Pair<Float?, Float?>? = null
    var scrubbed = false
    val touch = ChartTouch(onScrub = { scrubbed = true }, onSelect = { a, b -> selected = a to b })
    val gesture = launch { touch.during { touch.select(10f, 30f); awaitCancellation() } }
    testScheduler.advanceUntilIdle()
    assertEquals(10f to 30f, selected)
    gesture.cancel()
    gesture.join()
    assertEquals(null to null, selected)
    assertEquals(false, scrubbed)
  }

  @Test
  fun aGestureThatShowedNothingClearsNothing() {
    var calls = 0
    val touch = ChartTouch(onScrub = { calls++ }, onSelect = { _, _ -> calls++ })
    touch.during {}
    assertEquals(0, calls)
  }

  @Test
  fun aScreenReaderStandsOnTheNewestPointThenTheNearestToTheCursor() {
    val times = points.map { it.time }
    assertEquals(3, scrubStop(times, null))
    assertEquals(1, scrubStop(times, t0.plusSeconds(70)))
    assertEquals(0, scrubStop(times, t0.minusSeconds(600)))
  }
}
