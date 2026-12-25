package casa.nerds.lookout.demo

import casa.nerds.lookout.integrations.AlertLines
import casa.nerds.lookout.integrations.EndedAlerts
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.integrations.RangeResponse
import casa.nerds.lookout.integrations.WeekUse
import casa.nerds.lookout.kube.KubeClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoMetricsTest {

  private val data =
    DemoData.parse(
      """
      {
        "capturedAt": "2026-12-07T16:30:00Z", "version": {}, "aggregated": {}, "documents": {}, "podTable": {}, "logs": {}, "history": {}, "services": {}, "kubelets": {},
        "lists": {
          "metrics.k8s.io/v1beta1/nodes": [{"metadata": {"name": "worker-1"}, "usage": {"cpu": "500000000n", "memory": "1Gi"}}, {"metadata": {"name": "cp-1"}, "usage": {"cpu": "100m", "memory": "512Mi"}}],
          "metrics.k8s.io/v1beta1/pods": [{"metadata": {"name": "jellyfin-1", "namespace": "media"}, "containers": [{"name": "jellyfin", "usage": {"cpu": "20m", "memory": "200Mi"}}]}]
        }
      }
      """
    )
  private val metrics = DemoMetrics(data)

  private fun ask(query: String, start: String, end: String, step: Int = 60, from: DemoMetrics = metrics) =
    Prom.parse(KubeClient.json.decodeFromString(RangeResponse.serializer(), from.range("https://demo/x?query=${java.net.URLEncoder.encode(query, "UTF-8")}&start=${java.time.Instant.parse(start).epochSecond}&end=${java.time.Instant.parse(end).epochSecond}&step=$step".toHttpUrl())))

  @Test
  fun aMachineMeetsWhatMetricsServerSaidAtTheCapture() {
    val cpu = ask(Prom.nodeCpu("worker-1"), "2026-12-07T15:30:00Z", "2026-12-07T16:30:00Z").single().points
    assertEquals(61, cpu.size)
    assertEquals(0.5, cpu.last().value, 0.08)
  }

  @Test
  fun aContainerIsNamedAndMeetsTheChartOfItsPod() {
    val pod = Prom.podMatcher(listOf("jellyfin-1"))
    val each = ask(Prom.cpuByContainer("media", pod), "2026-12-07T16:25:00Z", "2026-12-07T16:30:00Z").single()
    assertEquals(mapOf("pod" to "jellyfin-1", "container" to "jellyfin"), each.labels)
    assertEquals(ask(Prom.cpu("media", pod), "2026-12-07T16:25:00Z", "2026-12-07T16:30:00Z").single().points, each.points)
  }

  @Test
  fun aContainerHasWhatItUsedInTheWeek() {
    fun of(resource: String, set: String) =
      WeekUse.queries(resource, "media", WeekUse.podsOf("StatefulSet", set)!!, "jellyfin")!!.let { q ->
        fun points(query: String) = ask(query, "2026-11-30T16:30:00Z", "2026-12-07T16:30:00Z", 3600).firstOrNull()?.points.orEmpty()
        WeekUse.of(points(q.average), points(q.most))
      }
    val cpu = of("cpu", "jellyfin")!!
    assertEquals(java.time.Duration.ofDays(7), cpu.over)
    assertEquals("about what it uses now", 0.02, cpu.average, 0.015)
    assertTrue("the burst of each day is its peak", cpu.most > 2 * cpu.average)
    assertEquals("no pod of that name", null, of("cpu", "jelly"))
  }

  @Test
  fun theAfternoonBurstIsLoudOnWorker1AndTheSameAtAnyZoom() {
    val wide = ask(Prom.nodeCpu("worker-1"), "2026-12-07T10:30:00Z", "2026-12-07T16:30:00Z", 360).single().points
    val burst = wide.first { it.time == java.time.Instant.parse("2026-12-07T14:12:00Z") }.value
    assertTrue("burst $burst", burst > 1.5)
    val zoomed = ask(Prom.nodeCpu("worker-1"), "2026-12-07T14:00:00Z", "2026-12-07T14:30:00Z", 30).single().points
    assertEquals(burst, zoomed.first { it.time == java.time.Instant.parse("2026-12-07T14:12:00Z") }.value, 1e-6)
  }

  @Test
  fun twoAlertsOfTheLastDayAreOver() {
    val now = java.time.Instant.parse("2026-12-07T16:30:00Z")
    val ended = EndedAlerts.of(ask(EndedAlerts.QUERY, "2026-12-07T16:25:00Z", "2026-12-07T16:30:00Z", 300), now)
    assertEquals(listOf("NodeSystemSaturation", "NodeDiskIOSaturation"), ended.map { it.name })
    assertEquals(java.time.Instant.parse("2026-12-07T14:21:00Z"), ended.first().ended?.at)
    val early = EndedAlerts.of(ask(EndedAlerts.QUERY, "2026-12-07T02:15:00Z", "2026-12-07T02:20:00Z", 300), java.time.Instant.parse("2026-12-07T02:20:00Z"))
    assertEquals("one that would fire now is of the day before", 2, early.size)
  }

  @Test
  fun everyMachineHasItsSeriesForTheUsageOfMachines() {
    val all = ask(casa.nerds.lookout.kube.NodeUsageParse.Queries.MEMORY, "2026-12-07T16:25:00Z", "2026-12-07T16:30:00Z")
    assertEquals(setOf("worker-1", "cp-1"), all.map { it.labels["node"] }.toSet())
  }

  @Test
  fun nodeExporterAnswersForOneMachineAndForTheMachinesRow() {
    val ne = Prom.NodeExporter
    assertEquals(1, ask(ne.load("worker-1"), "2026-12-07T16:00:00Z", "2026-12-07T16:30:00Z").size)
    assertTrue(ask(ne.temperature("nowhere"), "2026-12-07T16:00:00Z", "2026-12-07T16:30:00Z").isEmpty())
    assertEquals(setOf("/var", "/system/state"), ask(ne.filesystems("cp-1"), "2026-12-07T16:00:00Z", "2026-12-07T16:30:00Z").map { it.labels["mountpoint"] }.toSet())
    val pressure = ask(ne.MEMORY_PRESSURE_BY_NODE, "2026-12-07T16:25:00Z", "2026-12-07T16:30:00Z").associate { it.labels["node"] to it.points.last().value }
    assertEquals(setOf("worker-1", "cp-1"), pressure.keys)
    // The CPU of a machine is not taken for one of node-exporter's own series.
    assertEquals(0.5, ask(Prom.nodeCpu("worker-1"), "2026-12-07T16:25:00Z", "2026-12-07T16:30:00Z").single().points.last().value, 0.08)
  }

  @Test
  fun podsAndUnknownQueries() {
    val pods = ask(Prom.cpu("media", Prom.podMatcher(listOf("jellyfin-1"))), "2026-12-07T16:00:00Z", "2026-12-07T16:30:00Z").single()
    assertEquals(0.02, pods.points.last().value, 0.005)
    assertTrue(ask("up", "2026-12-07T16:00:00Z", "2026-12-07T16:30:00Z").isEmpty())
  }

  @Test
  fun theClaimAnAlertIsAboutPassesItsRuleWhenTheAlertStarts() {
    fun volume(claim: String, used: Int) = """{"name": "data", "usedBytes": $used, "capacityBytes": 1000, "pvcRef": {"name": "$claim", "namespace": "databases"}}"""
    val filling =
      DemoMetrics(
        DemoData.parse(
          """
          {
            "capturedAt": "2026-12-07T16:30:00Z", "version": {}, "aggregated": {}, "documents": {}, "podTable": {}, "logs": {}, "history": {}, "services": {},
            "kubelets": {"worker-1": {"/stats/summary": {"pods": [{"volume": [${volume("pg-main-1", 962)}, ${volume("pg-main-2", 270)}]}]}}},
            "lists": {"v1/nodes": [{"metadata": {"name": "worker-1"}}]}
          }
          """
        )
      )
    val alert = mapOf("alertname" to "KubePersistentVolumeFillingUp", "namespace" to "databases", "persistentvolumeclaim" to "pg-main-1")
    val query = "kubelet_volume_stats_available_bytes / kubelet_volume_stats_capacity_bytes"
    assertEquals(2, ask(query, "2026-12-07T16:25:00Z", "2026-12-07T16:30:00Z", from = filling).size)
    val points = ask(AlertLines.only(query, alert - "alertname"), "2026-12-07T14:30:00Z", "2026-12-07T16:30:00Z", from = filling).single().points
    assertEquals(0.038, points.last().value, 1e-6)
    val passed = points.first { it.value < 0.05 }.time
    assertEquals("49 min before the capture", java.time.Instant.parse("2026-12-07T15:41:00Z"), passed)
  }
}
