package casa.nerds.lookout.integrations

import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.KubeClient
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromTest {
  @Test
  fun aWindowEndedJustBeforeIsPolledUntilTheStoreSettledThenReadOnce() {
    val now = Instant.parse("2026-12-13T12:00:00Z")
    val recent = MetricWindow(Duration.ofHours(1), now.minusSeconds(60))
    assertEquals(Resource.POLL, recent.poll(now))
    assertEquals(Duration.ofMinutes(1), recent.untilSettled(now))
    val settled = now.plus(recent.untilSettled(now))
    assertTrue(recent.poll(settled) > Resource.POLL)
    assertNull(recent.untilSettled(settled))
    assertNull(MetricWindow(Duration.ofHours(1), now.minusSeconds(300)).untilSettled(now))
    assertNull(MetricWindow.HOUR.untilSettled(now))
  }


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
    assertEquals(
      "sum(rate(container_cpu_usage_seconds_total{id=\"/\",node=\"a\"}[10080s])) or " +
        "sum(rate(node_cpu_seconds_total{mode!~\"idle|iowait|steal\"}[10080s]) * on(instance) group_left(nodename) node_uname_info{nodename=\"a\"})",
      MetricWindow.WEEK.stretch(Prom.nodeCpu("a")),
    )
    // Memory is a gauge: nothing to widen.
    assertEquals(Prom.nodeMemory("a"), MetricWindow.WEEK.stretch(Prom.nodeMemory("a")))
  }

  @Test
  fun aNodeFallsBackToNodeExporterWhereItsRootCgroupIsDropped() {
    // kube-prometheus-stack drops the cgroups without a pod, the root one included: node-exporter
    // answers instead, joined to the Node by the host name the machine reports.
    assertEquals(
      "sum(container_memory_working_set_bytes{id=\"/\",node=\"w1\"}) or " +
        "sum((node_memory_MemTotal_bytes - node_memory_MemAvailable_bytes) * on(instance) group_left(nodename) node_uname_info{nodename=\"w1\"})",
      Prom.nodeMemory("w1"),
    )
    assertEquals(
      "sum by (node) (label_replace(rate(node_cpu_seconds_total{mode!~\"idle|iowait|steal\"}[5m]) * on(instance) group_left(nodename) node_uname_info, \"node\", \"\$1\", \"nodename\", \"(.*)\"))",
      Prom.NodeExporter.byNode(Prom.NodeExporter.CPU),
    )
  }

  @Test
  fun barsAreAtLeastFiveMinutesWideAndKeepTheRateOverOneBar() {
    assertEquals(listOf(1, 3, 6, 12, 24, 24, 24), MetricWindow.entries.map { it.bars })
    assertEquals(listOf(300L, 300L, 300L, 300L, 900L, 3600L, 25200L), MetricWindow.entries.map { it.step(it.bars) })
    // A bar of a short window still spans 5 minutes: its increase keeps the 5 minute range.
    assertEquals(q0(), MetricWindow.MINUTES_15.stretch(q0(), MetricWindow.MINUTES_15.bars))
    val q = Prom.restarts("media", Prom.podMatcher(listOf("a")))
    assertEquals("sum(increase(kube_pod_container_status_restarts_total{namespace=\"media\",pod=~\"a\"}[5m]))", MetricWindow.HOUR.stretch(q, MetricWindow.HOUR.bars))
    assertEquals(q.replace("[5m]", "[3600s]"), MetricWindow.DAY.stretch(q, MetricWindow.DAY.bars))
  }

  private fun q0() = Prom.restarts("media", Prom.podMatcher(listOf("a")))

  @Test
  fun shortWindowsRateOverTwoMinutes() {
    val q = Prom.nodeCpu("a")
    assertEquals(q.replace("[5m]", "[2m]"), MetricWindow.MINUTES_15.stretch(q))
    assertEquals(q.replace("[5m]", "[2m]"), MetricWindow.MINUTES_30.stretch(q))
    assertEquals(15L, MetricWindow.MINUTES_5.step())
  }

  @Test
  fun aWindowWithAnEndIsAtLeastFiveMinutesAndNeverPastNow() {
    val now = java.time.Instant.parse("2026-12-07T16:31:00Z")
    val w = MetricWindow.between(now.minusSeconds(3600), now.minusSeconds(3540), now)
    assertEquals(java.time.Duration.ofMinutes(5), w.duration)
    assertEquals(now.minusSeconds(3570 - 150), w.end)
    val late = MetricWindow.between(now.minusSeconds(600), now.plusSeconds(600), now)
    assertEquals(now, late.end)
    assertEquals(java.time.Duration.ofMinutes(20), late.duration)
    assertEquals("last3600", MetricWindow.HOUR.key)
    assertEquals(listOf("5 min", "15 min", "30 min", "1 h", "6 h", "24 h", "7 d"), MetricWindow.entries.map { it.label })
  }

  @Test
  fun aPickedWindowWhoseEndComesFirstEndsOnTheNextDay() {
    val zone = java.time.ZoneId.of("Europe/Paris")
    val now = java.time.Instant.parse("2026-12-10T12:00:00Z")
    val day = java.time.LocalDate.of(2026, 12, 7)
    val night = MetricWindow.picked(day, java.time.LocalTime.of(23, 0), java.time.LocalTime.of(1, 30), zone, now)!!
    assertEquals(java.time.Instant.parse("2026-12-08T00:30:00Z"), night.end)
    assertEquals(java.time.Duration.ofMinutes(150), night.duration)
    val afternoon = MetricWindow.picked(day, java.time.LocalTime.of(14, 0), java.time.LocalTime.of(14, 30), zone, now)!!
    assertEquals(java.time.Instant.parse("2026-12-07T13:30:00Z"), afternoon.end)
    // The same time twice is a whole day, ending at that time the next day.
    assertEquals(java.time.Duration.ofDays(1), MetricWindow.picked(day, java.time.LocalTime.of(9, 0), java.time.LocalTime.of(9, 0), zone, now)!!.duration)
  }

  @Test
  fun aPickedWindowThatEndsLaterTodayKeepsItsStartAndEndsNow() {
    val zone = java.time.ZoneId.of("Europe/Paris")
    // 13:00 in Paris.
    val now = java.time.Instant.parse("2026-12-10T12:00:00Z")
    val today = java.time.LocalDate.of(2026, 12, 10)
    val running = MetricWindow.picked(today, java.time.LocalTime.of(12, 0), java.time.LocalTime.of(14, 0), zone, now)!!
    assertEquals(now, running.end)
    assertEquals(java.time.Duration.ofHours(1), running.duration)
    // Cut to less than the shortest window, it stretches back from now.
    val late = MetricWindow.picked(today, java.time.LocalTime.of(12, 58), java.time.LocalTime.of(14, 0), zone, now)!!
    assertEquals(now, late.end)
    assertEquals(MetricWindow.SHORTEST, late.duration)
    // A window that starts later has nothing to show yet.
    assertEquals(null, MetricWindow.picked(today, java.time.LocalTime.of(18, 0), java.time.LocalTime.of(19, 0), zone, now))
    // A night that starts later today is last night.
    val lastNight = MetricWindow.picked(today, java.time.LocalTime.of(22, 0), java.time.LocalTime.of(6, 0), zone, now)!!
    assertEquals(java.time.Instant.parse("2026-12-10T05:00:00Z"), lastNight.end)
    assertEquals(java.time.Duration.ofHours(8), lastNight.duration)
  }

  @Test
  fun aWindowWithAnEndIsReadAgainUntilItIsWellPast() {
    val now = java.time.Instant.parse("2026-12-10T12:00:00Z")
    assertEquals(casa.nerds.lookout.data.Resource.POLL, MetricWindow.HOUR.poll(now))
    assertEquals(casa.nerds.lookout.data.Resource.POLL, MetricWindow(java.time.Duration.ofMinutes(30), now.minusSeconds(60)).poll(now))
    assertEquals(true, MetricWindow(java.time.Duration.ofMinutes(30), now.minusSeconds(600)).poll(now) > casa.nerds.lookout.data.Resource.POLL * 1000)
  }

  @Test
  fun windowLabelsSayTheDayOnlyWhenItIsNotToday() {
    val zone = java.time.ZoneOffset.UTC
    val now = java.time.Instant.parse("2026-12-07T16:31:00Z")
    fun at(s: String) = java.time.Instant.parse(s)
    assertEquals("14:02–14:17", WindowLabel.between(at("2026-12-07T14:02:00Z"), at("2026-12-07T14:17:00Z"), zone, now))
    assertEquals("3 Dec 14:02–14:17", WindowLabel.between(at("2026-12-03T14:02:00Z"), at("2026-12-03T14:17:00Z"), zone, now))
    assertEquals("6 Dec 23:00 – 7 Dec 01:00", WindowLabel.between(at("2026-12-06T23:00:00Z"), at("2026-12-07T01:00:00Z"), zone, now))
    assertEquals("3 Dec 2025 14:02–14:17", WindowLabel.between(at("2025-12-03T14:02:00Z"), at("2025-12-03T14:17:00Z"), zone, now))
  }

  @Test
  fun theShareOfTheTimeALimitHoldsAContainerIsItsStoppedPeriodsOverAllOfThem() {
    val q = Prom.cpuHeld("media", Prom.podMatcher(listOf("a", "b")))
    fun rate(series: String) = "sum by (container) (rate(container_cpu_cfs_$series{namespace=\"media\",pod=~\"a|b\",container!=\"\",container!=\"POD\"}[5m]))"
    assertEquals("${rate("throttled_periods_total")} / ${rate("periods_total")}", q)
    assertEquals(q.replace("[5m]", "[1440s]"), MetricWindow.DAY.stretch(q))
  }

  @Test
  fun theWaitsOfPodsAreThoseOfTheOneThatWaitsTheMost() {
    val matcher = Prom.podMatcher(listOf("a", "b"))
    val q = Prom.diskWaits("media", matcher)
    assertEquals("100 * max(rate(container_pressure_io_waiting_seconds_total{namespace=\"media\",pod=~\"a|b\"}[5m]))", q)
    assertEquals(q.replace("_io_", "_memory_"), Prom.memoryWaits("media", matcher))
    assertEquals(q.replace("[5m]", "[1440s]"), MetricWindow.DAY.stretch(q))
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

  @Test
  fun aMachinesFilesystemsLeaveOutPodVolumesAndNetworkMounts() {
    for (q in listOf(Prom.NodeExporter.filesystems("a"), Prom.NodeExporter.FULLEST_BY_NODE)) {
      assertTrue(q, "mountpoint!~\"/var/lib/kubelet/.+|/run/.+\"" in q)
      assertTrue(q, "nfs.*|cifs|smb.*|fuse.*|ceph" in q)
    }
  }

  @Test
  fun aMachinesPodsAreTheOnesThatHoldAPlace() {
    val q = Prom.NodeExporter.pods("a")
    assertTrue(q, "kube_pod_status_phase{phase=~\"Pending|Running\"} == 1" in q)
    // Two kube-state-metrics replicas report each pod twice: each pod counts once.
    assertTrue(q, q.startsWith("count(count by (namespace, pod) ("))
  }
}
