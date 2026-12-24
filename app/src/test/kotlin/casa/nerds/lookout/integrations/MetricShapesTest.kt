package casa.nerds.lookout.integrations

import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class MetricShapesTest {

  private fun points(vararg values: Double) = values.mapIndexed { i, v -> Point(Instant.ofEpochSecond(1_796_400_000L + i * 300), v) }

  @Test
  fun restartBarsDropThePointBeforeTheWindow() {
    // 12 steps answer 13 points; the first counts the 5 minutes before the hour.
    val series = points(4.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 2.0, 0.0, 0.0, 0.0, 0.0)
    val bars = MetricShapes.restartBars(series, 12, 300, series.last().time)
    assertEquals(listOf(0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 2.0, 0.0, 0.0, 0.0, 0.0), bars)
    assertEquals(3, RestartHistory(bars).total)
  }

  @Test
  fun restartBarsKeepTheirPlaceInTimeAndNeverGoUnderZero() {
    // A series that began 10 minutes ago, read a few seconds after its last point.
    val late = points(2.0, Double.NaN, -0.2, 3.0)
    val bars = MetricShapes.restartBars(late, 12, 300, late.last().time.plusSeconds(20))
    assertEquals(List(8) { 0.0 } + listOf(2.0, 0.0, 0.0, 3.0), bars)
  }

  @Test
  fun anExtrapolatedIncreaseCountsWholeRestarts() {
    assertEquals(2, RestartHistory(listOf(1.02, 0.0, 1.03)).total)
    assertEquals(0, RestartHistory(null).total)
  }

  private fun series(claim: String, vararg values: Double) = Series(mapOf("persistentvolumeclaim" to claim), points(*values))

  @Test
  fun volumeFillIsUsedOverCapacityPerClaimInTheOrderAsked() {
    val fills =
      MetricShapes.volumeFills(
        listOf("b", "a", "gone"),
        used = listOf(series("a", 10.0, 20.0, 45.0), series("b", 1e9, 1e9, 1e9)),
        capacity = listOf(series("a", 100.0, 100.0, 50.0), series("b", 4e9, 4e9, 4e9)),
      )
    assertEquals(listOf("b", "a", "gone"), fills.map { it.claim })
    val (b, a, gone) = fills
    assertEquals(listOf(25.0, 25.0, 25.0), b.percent.map { it.value })
    assertEquals(0.0, b.trend!!, 1e-9)
    assertEquals(false, b.warn)
    // A resized claim: each point is read against the capacity of its time.
    assertEquals(listOf(10.0, 20.0, 90.0), a.percent.map { it.value })
    assertEquals(90.0, a.now!!, 1e-9)
    assertEquals(80.0, a.trend!!, 1e-9)
    assertEquals(45.0, a.used!!, 1e-9)
    assertEquals(50.0, a.capacity!!, 1e-9)
    assertEquals(true, a.warn)
    assertEquals(VolumeFill("gone", emptyList(), null, null), gone)
    assertEquals(null, gone.trend)
    assertEquals(false, gone.warn)
  }

  @Test
  fun volumeFillWarnsFromEightyFivePercentAndSkipsWhatItCannotDivide() {
    val fill = MetricShapes.volumeFills(listOf("a"), listOf(series("a", 1.0, 84.9, 85.0)), listOf(series("a", 0.0, 100.0, 100.0))).single()
    assertEquals(listOf(84.9, 85.0), fill.percent.map { it.value })
    assertEquals(true, fill.warn)
    // Used without a capacity at the same time is not a percent.
    assertEquals(emptyList<Point>(), MetricShapes.volumeFills(listOf("a"), listOf(series("a", 1.0)), emptyList()).single().percent)
  }

  private fun held(container: String, vararg values: Double) = Series(mapOf("container" to container), points(*values))

  @Test
  fun aContainerItsCpuLimitStopsAQuarterOfTheTimeIsToldWithItsShareOfTheWindow() {
    // Idle, it has no period: no share either.
    val held = MetricShapes.cpuHeld(listOf(held("app", 0.2, 0.5, Double.NaN, 0.44)))!!
    assertEquals(0.38, held.share, 1e-9)
    assertEquals("Held back by its CPU limit 38 % of the time", held.said.en())
    assertEquals("app is held back by its CPU limit 90 % of the time", MetricShapes.cpuHeld(listOf(held("proxy", 0.3), held("app", 0.9)))!!.said.en())
  }

  @Test
  fun aLimitThatIsSeldomReachedIsNotTold() {
    assertEquals(null, MetricShapes.cpuHeld(listOf(held("app", 0.1, 0.39))))
    assertEquals(null, MetricShapes.cpuHeld(listOf(held("app", Double.NaN))))
    assertEquals("the store has not these series", null, MetricShapes.cpuHeld(emptyList()))
  }
}
