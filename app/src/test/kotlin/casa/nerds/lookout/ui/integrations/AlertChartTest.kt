package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.text.en
import casa.nerds.lookout.ui.components.ChartUnit
import casa.nerds.lookout.ui.components.figures
import casa.nerds.lookout.ui.components.seconds
import casa.nerds.lookout.ui.components.valueAxis
import org.junit.Assert.assertEquals
import org.junit.Test

class AlertChartTest {

  @Test
  fun theNamesOfARuleTellWhatItCounts() {
    fun assertMeasure(expected: Measure, vararg exprs: String) = exprs.forEach { assertEquals(it, expected, Measure.of(it)) }
    assertMeasure(Measure.BYTES, "node_memory_MemAvailable_bytes", """sum(container_memory_working_set_bytes{path="/a"}) by (pod)""")
    assertMeasure(Measure.SECONDS, "certmanager_certificate_expiration_timestamp_seconds - time()", "time () - x_timestamp_seconds", "histogram_quantile(0.99, sum(rate(http_request_duration_seconds_bucket[5m])) by (le))", "node_timex_offset_seconds")
    assertMeasure(
      Measure.NUMBER,
      "kubelet_volume_stats_available_bytes / kubelet_volume_stats_capacity_bytes", "rate(node_network_receive_bytes_total[5m])", "rate(container_cpu_usage_seconds_total[5m])",
      "count(x_bytes)", "x_timestamp_seconds", "kube_deployment_spec_replicas", """up{job="time()"}""",
    )
  }

  @Test
  fun aNumberReadsInThreeFigures() {
    assertEquals(listOf("0", "0.038", "0.9", "12.5", "3", "1.24 k", "2.5 M", "8.59 G", "-40"), listOf(0.0, 0.038, 0.9, 12.51, 3.0, 1240.0, 2.5e6, 8_589_934_592.0, -40.0).map(::figures))
    assertEquals(listOf("0.25 s", "15 min", "1.5 h", "20.8 d"), listOf(0.25, 900.0, 5400.0, 1_800_000.0).map(::seconds))
    assertEquals("Infinity", figures(Double.POSITIVE_INFINITY))
  }

  @Test
  fun theAxisCountsAsTheValuesDo() {
    assertEquals("0.05", valueAxis(0.05, ChartUnit.NUMBER, 1).last().label.en())
    assertEquals("2 k", valueAxis(1_900.0, ChartUnit.NUMBER, 1).last().label.en())
    assertEquals("20 d", valueAxis(1_700_000.0, ChartUnit.SECONDS, 1).last().label.en())
  }
}
