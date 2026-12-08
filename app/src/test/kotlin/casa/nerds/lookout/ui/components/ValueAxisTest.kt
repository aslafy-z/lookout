package casa.nerds.lookout.ui.components

import casa.nerds.lookout.text.en
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class ValueAxisTest {

  private fun labels(top: Double, unit: ChartUnit, intervals: Int = 2) = valueAxis(top, unit, intervals).map { it.label.en() }

  private fun BigDecimal.plain() = stripTrailingZeros().toPlainString()

  private fun values(top: Double, unit: ChartUnit, intervals: Int = 2) = valueAxis(top, unit, intervals).map { it.value }

  @Test
  fun aStepIsTheSmallestNiceNumberThatHoldsTheTarget() {
    assertEquals("4", niceStep(3.815, whole = false).plain())
    assertEquals("2.5", niceStep(2.1, whole = false).plain())
    assertEquals("10", niceStep(8.5, whole = false).plain())
    assertEquals("0.06", niceStep(0.055, whole = false).plain())
    assertEquals("50", niceStep(50.0, whole = false).plain())
    assertEquals("250", niceStep(210.0, whole = false).plain())
  }

  @Test
  fun aCountStepsInWholeNumbers() {
    assertEquals("1", niceStep(0.4, whole = true).plain())
    assertEquals("3", niceStep(2.1, whole = true).plain())
    assertEquals("25", niceStep(21.0, whole = true).plain())
  }

  @Test
  fun theAxisEndsClosestAboveTheTopWithTheMoreStepsOnATie() {
    assertEquals("4" to 2, niceSteps(7.63, 2, whole = false).let { (step, n) -> step.plain() to n })
    assertEquals("50" to 2, niceSteps(100.0, 2, whole = false).let { (step, n) -> step.plain() to n })
    // One step to 3 ends closer than two of 2 to 4.
    assertEquals("3" to 1, niceSteps(3.0, 2, whole = true).let { (step, n) -> step.plain() to n })
    assertEquals("8" to 1, niceSteps(7.63, 1, whole = false).let { (step, n) -> step.plain() to n })
  }

  @Test
  fun coresReadInCoresFromOneCoreOn() {
    assertEquals(listOf("0", "4 cores", "8 cores"), labels(7.63, ChartUnit.CORES))
    assertEquals(listOf(0.0, 4.0, 8.0), values(7.63, ChartUnit.CORES))
    assertEquals(listOf("0", "1 core", "2 cores"), labels(1.7, ChartUnit.CORES))
    assertEquals(listOf("0", "0.6 cores", "1.2 cores"), labels(1.1, ChartUnit.CORES))
  }

  @Test
  fun lessThanACoreReadsInMillicoresUntilACoreEndsAsClose() {
    assertEquals(listOf("0", "250 m", "500 m"), labels(0.42, ChartUnit.CORES))
    assertEquals(listOf("0", "40 m", "80 m"), labels(0.075, ChartUnit.CORES))
    assertEquals(listOf("0", "0.5 cores", "1 core"), labels(0.95, ChartUnit.CORES))
    assertEquals(listOf(0.0, 0.5, 1.0), values(0.95, ChartUnit.CORES))
  }

  @Test
  fun memoryStepsInTheBinaryUnitItReadsIn() {
    val mib = 1024.0 * 1024
    assertEquals(listOf("0", "1 GiB", "2 GiB"), labels(1.7 * 1024 * mib, ChartUnit.BYTES))
    assertEquals(listOf("0", "400 MiB", "800 MiB"), labels(700 * mib, ChartUnit.BYTES))
    assertEquals(listOf(0.0, 400 * mib, 800 * mib), values(700 * mib, ChartUnit.BYTES))
    assertEquals(listOf("0", "500 MiB", "1000 MiB"), labels(980 * mib, ChartUnit.BYTES))
    assertEquals(listOf("0", "0.5 GiB", "1 GiB"), labels(1020 * mib, ChartUnit.BYTES))
  }

  @Test
  fun ratesStepInDecimalUnits() {
    assertEquals(listOf("0", "2 kB/s", "4 kB/s"), labels(3400.0, ChartUnit.BYTES_PER_SECOND))
    assertEquals(listOf("0", "1 MB/s", "2 MB/s"), labels(1.7e6, ChartUnit.BYTES_PER_SECOND))
    assertEquals(listOf("0", "300 B/s", "600 B/s"), labels(512.0, ChartUnit.BYTES_PER_SECOND))
    assertEquals(listOf("0", "0.8 MB/s", "1.6 MB/s"), labels(1.6e6, ChartUnit.BYTES_PER_SECOND))
  }

  @Test
  fun aShareReachesItsCeiling() {
    assertEquals(listOf("0", "50 %", "100 %"), labels(100.0, ChartUnit.PERCENT))
    assertEquals(listOf("0", "20 %", "40 %"), labels(37.0, ChartUnit.PERCENT))
  }

  @Test
  fun countsStayWhole() {
    assertEquals(listOf("0", "1"), labels(1.0, ChartUnit.COUNT))
    assertEquals(listOf("0", "3"), labels(3.0, ChartUnit.COUNT))
    assertEquals(listOf("0", "4", "8"), labels(7.0, ChartUnit.COUNT))
  }

  @Test
  fun twoLabelsWhenThreeDoNotFit() {
    assertEquals(listOf("0", "8 cores"), labels(7.63, ChartUnit.CORES, intervals = 1))
    assertEquals(listOf("0", "100 %"), labels(100.0, ChartUnit.PERCENT, intervals = 1))
  }

  @Test
  fun nothingToReachStillDrawsOneStep() {
    assertEquals(listOf("0", "1 m"), labels(0.0, ChartUnit.CORES))
    assertEquals(listOf("0", "1 B/s"), labels(Double.NaN, ChartUnit.BYTES_PER_SECOND))
  }
}
