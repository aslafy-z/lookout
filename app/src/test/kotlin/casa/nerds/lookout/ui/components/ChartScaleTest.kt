package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class ChartScaleTest {

  private val request = ChartLevel("requests 100 m", 0.1, dashed = true)
  private val limit = ChartLevel("limit 4 cores", 4.0, dashed = false, reference = true)

  @Test
  fun aLevelFarAboveThePeakLeavesTheAxisToTheData() {
    val scale = chartScale(peak = 0.195, levels = listOf(request, limit))
    assertEquals(0.195, scale.top, 0.0)
    assertEquals(listOf(request), scale.drawn)
    assertEquals(listOf(limit), scale.offScale)
  }

  @Test
  fun aLevelWithinTwiceThePeakIsDrawnAndReached() {
    val scale = chartScale(peak = 2.5, levels = listOf(request, limit))
    assertEquals(4.0, scale.top, 0.0)
    assertEquals(listOf(request, limit), scale.drawn)
  }

  @Test
  fun aCeilingIsAlwaysReachedAndALevelWithoutAValueIsNeitherDrawnNorOff() {
    val warn = ChartLevel("warned from 85 %", 85.0, dashed = false)
    val scale = chartScale(peak = 12.0, levels = listOf(warn, ChartLevel("no limit", null, dashed = false)), ceiling = 100.0)
    assertEquals(100.0, scale.top, 0.0)
    assertEquals(listOf(warn), scale.drawn)
    assertEquals(emptyList<ChartLevel>(), scale.offScale)
  }

  @Test
  fun aPeakOfZeroScalesToTheLowestLevel() {
    val scale = chartScale(peak = 0.0, levels = listOf(request, limit))
    assertEquals(0.1, scale.top, 0.0)
    assertEquals(listOf(request), scale.drawn)
    assertEquals(listOf(limit), scale.offScale)
  }
}
