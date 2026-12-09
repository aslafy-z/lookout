package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class MetricLineTest {

  @Test
  fun aChartOnItsFirstReadSaysItReads() {
    assertEquals(MetricLine.READING, metricLine(answered = false, failed = false, noCluster = false, refreshing = true, down = false))
    // A failed first read asked again reads again: no failure in its place meanwhile.
    assertEquals(MetricLine.READING, metricLine(answered = false, failed = true, noCluster = false, refreshing = true, down = false))
  }

  @Test
  fun aFailedFirstReadSaysWhy() {
    assertEquals(MetricLine.FAILED, metricLine(answered = false, failed = true, noCluster = false, refreshing = false, down = false))
    assertEquals(MetricLine.NO_CLUSTER, metricLine(answered = false, failed = false, noCluster = true, refreshing = false, down = false))
  }

  @Test
  fun aDrawnChartSaysOnlyThatItMayBeOld() {
    assertEquals(MetricLine.NONE, metricLine(answered = true, failed = false, noCluster = false, refreshing = true, down = false))
    assertEquals(MetricLine.STALE, metricLine(answered = true, failed = true, noCluster = false, refreshing = false, down = false))
  }

  @Test
  fun aStoreDownIsToldByThePanelAlone() {
    assertEquals(MetricLine.NONE, metricLine(answered = false, failed = true, noCluster = false, refreshing = false, down = true))
    assertEquals(MetricLine.NONE, metricLine(answered = true, failed = true, noCluster = false, refreshing = false, down = true))
  }
}
