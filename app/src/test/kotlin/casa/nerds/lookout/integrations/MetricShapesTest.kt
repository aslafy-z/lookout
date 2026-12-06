package casa.nerds.lookout.integrations

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class MetricShapesTest {

  private fun points(vararg values: Double) = values.mapIndexed { i, v -> Point(Instant.ofEpochSecond(1_796_400_000L + i * 300), v) }

  @Test
  fun restartBarsDropThePointBeforeTheWindow() {
    // 12 steps answer 13 points; the first counts the 5 minutes before the hour.
    val series = points(4.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 2.0, 0.0, 0.0, 0.0, 0.0)
    val bars = MetricShapes.restartBars(series, 12)
    assertEquals(12, bars.size)
    assertEquals(3, RestartHistory(bars).total)
  }

  @Test
  fun restartBarsSkipGapsAndNeverGoUnderZero() {
    assertEquals(listOf(1.0, 0.0), MetricShapes.restartBars(points(1.0, Double.NaN, -0.2), 12))
  }

  @Test
  fun anExtrapolatedIncreaseCountsWholeRestarts() {
    assertEquals(2, RestartHistory(listOf(1.02, 0.0, 1.03)).total)
    assertEquals(0, RestartHistory(null).total)
  }
}
