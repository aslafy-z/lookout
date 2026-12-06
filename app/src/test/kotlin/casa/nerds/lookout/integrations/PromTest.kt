package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import org.junit.Assert.assertEquals
import org.junit.Test

class PromTest {

  @Test
  fun parsesAMatrix() {
    val json =
      """{"status":"success","data":{"resultType":"matrix","result":[{"metric":{"pod":"p"},"values":[[1796405700,"0.25"],[1796405760.5,"0.5"],[1796405820,"NaN"]]}]}}"""
    val series = Prom.parse(KubeClient.json.decodeFromString(RangeResponse.serializer(), json)).single()
    assertEquals(mapOf("pod" to "p"), series.labels)
    assertEquals(listOf(0.25, 0.5), series.points.map { it.value }.filter { !it.isNaN() })
    assertEquals(1796405760500, series.points[1].time.toEpochMilli())
  }

  @Test
  fun escapesPodNamesInMatchers() {
    assertEquals("""pod=~"a|b\\.c"""", Prom.podMatcher(listOf("a", "b.c")))
  }

  @Test(expected = IllegalStateException::class)
  fun surfacesQueryErrors() {
    Prom.parse(RangeResponse(status = "error", error = "bad query"))
  }

  @Test
  fun oneHourKeepsTheFiveMinuteRate() {
    val q = Prom.nodeCpu("a")
    assertEquals(q, MetricWindow.HOUR.stretch(q))
    // 6 h over 60 points is a 6 minute step, already wider than 5 minutes.
    assertEquals(q.replace("[5m]", "[360s]"), MetricWindow.HOURS_6.stretch(q))
  }

  @Test
  fun longWindowsRateOverTheStep() {
    assertEquals(1440L, MetricWindow.DAY.step())
    assertEquals("sum(rate(container_cpu_usage_seconds_total{id=\"/\",node=\"a\"}[10080s]))", MetricWindow.WEEK.stretch(Prom.nodeCpu("a")))
    // Memory is a gauge: nothing to widen.
    assertEquals(Prom.nodeMemory("a"), MetricWindow.WEEK.stretch(Prom.nodeMemory("a")))
  }

  @Test
  fun barsAreAtLeastFiveMinutesWideAndKeepTheRateOverOneBar() {
    assertEquals(listOf(12, 24, 24, 24), MetricWindow.entries.map { it.bars })
    assertEquals(listOf(300L, 900L, 3600L, 25200L), MetricWindow.entries.map { it.step(it.bars) })
    val q = Prom.restarts("media", Prom.podMatcher(listOf("a")))
    assertEquals("sum(increase(kube_pod_container_status_restarts_total{namespace=\"media\",pod=~\"a\"}[5m]))", MetricWindow.HOUR.stretch(q, MetricWindow.HOUR.bars))
    assertEquals(q.replace("[5m]", "[3600s]"), MetricWindow.DAY.stretch(q, MetricWindow.DAY.bars))
  }

  @Test
  fun networkRatesAreByPodAndCoverTheStepOnLongWindows() {
    val q = Prom.networkReceive("media", Prom.podMatcher(listOf("a", "b")))
    assertEquals("sum(rate(container_network_receive_bytes_total{namespace=\"media\",pod=~\"a|b\"}[5m]))", q)
    assertEquals(q.replace("receive", "transmit"), Prom.networkTransmit("media", Prom.podMatcher(listOf("a", "b"))))
    assertEquals(q.replace("[5m]", "[1440s]"), MetricWindow.DAY.stretch(q))
  }

  @Test
  fun volumeQueriesKeepOneSeriesPerClaim() {
    val matcher = Prom.claimMatcher(listOf("data-db-0", "data.old"))
    assertEquals("""persistentvolumeclaim=~"data-db-0|data\\.old"""", matcher)
    assertEquals(
      """max by (persistentvolumeclaim) (kubelet_volume_stats_used_bytes{namespace="media",persistentvolumeclaim=~"data-db-0|data\\.old"})""",
      Prom.volumeUsed("media", matcher),
    )
    assertEquals(Prom.volumeUsed("media", matcher).replace("used", "capacity"), Prom.volumeCapacity("media", matcher))
  }
}
