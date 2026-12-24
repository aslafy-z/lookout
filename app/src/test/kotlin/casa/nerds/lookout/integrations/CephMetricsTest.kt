package casa.nerds.lookout.integrations

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CephMetricsTest {

  private val at = Instant.parse("2026-12-06T10:00:00Z")

  /** A series whose last value is [value], after an older one that must not be read. */
  private fun series(name: String, value: Double, namespace: String? = "rook-ceph", vararg labels: Pair<String, String>) =
    Series(mapOf("__name__" to name) + listOfNotNull(namespace?.let { "namespace" to it }) + labels, listOf(Point(at.minusSeconds(60), 999.0), Point(at, value)))

  private fun pg(state: String, pool: String, count: Int, namespace: String? = "rook-ceph") = series("ceph_pg_$state", count.toDouble(), namespace, "pool_id" to pool)

  /** A cluster that lost a host: two pools, some groups inactive, recovery under way. */
  private val hostDown =
    listOf(
      pg("total", "1", 32), pg("total", "2", 96),
      pg("active", "1", 32), pg("active", "2", 85),
      pg("clean", "1", 32), pg("clean", "2", 20),
      pg("degraded", "1", 0), pg("degraded", "2", 60),
      pg("undersized", "2", 65),
      pg("peering", "2", 4),
      pg("down", "2", 7),
      pg("recovering", "2", 3),
      pg("scrubbing", "2", 5),
      pg("remapped", "2", 12),
      series("ceph_pool_metadata", 1.0, "rook-ceph", "pool_id" to "1", "name" to ".mgr"),
      series("ceph_pool_metadata", 1.0, "rook-ceph", "pool_id" to "2", "name" to "safe-fast"),
      series("ceph_pool_stored", 4.0e12, "rook-ceph", "pool_id" to "2"),
      series("ceph_pool_max_avail", 9.0e12, "rook-ceph", "pool_id" to "2"),
      series("ceph_pool_objects", 1200000.0, "rook-ceph", "pool_id" to "2"),
      series("ceph_pool_percent_used", 0.31, "rook-ceph", "pool_id" to "2"),
      series("ceph_pool_recovering_objects_per_sec", 40.0, "rook-ceph", "pool_id" to "2"),
      series("ceph_pool_recovering_objects_per_sec", 2.0, "rook-ceph", "pool_id" to "1"),
      series("ceph_pool_recovering_bytes_per_sec", 1.5e8, "rook-ceph", "pool_id" to "2"),
      series("ceph_num_objects_degraded", 3000.0),
      series("ceph_num_objects_misplaced", 120.0),
      series("ceph_num_objects_unfound", 0.0),
      series("ceph_osd_up", 1.0, "rook-ceph", "ceph_daemon" to "osd.0"),
      series("ceph_osd_in", 1.0, "rook-ceph", "ceph_daemon" to "osd.0"),
      series("ceph_osd_stat_bytes", 4.0e12, "rook-ceph", "ceph_daemon" to "osd.0"),
      series("ceph_osd_stat_bytes_used", 3.5e12, "rook-ceph", "ceph_daemon" to "osd.0"),
      series("ceph_osd_up", 0.0, "rook-ceph", "ceph_daemon" to "osd.3"),
      series("ceph_osd_stat_bytes", 0.0, "rook-ceph", "ceph_daemon" to "osd.3"),
      series("ceph_osd_stat_bytes_used", 0.0, "rook-ceph", "ceph_daemon" to "osd.3"),
      series("ceph_osd_in", 0.0, "rook-ceph", "ceph_daemon" to "osd.3"),
      series("ceph_osd_up", 0.0, "rook-ceph", "ceph_daemon" to "osd.4"),
    )

  @Test
  fun placementGroupStatesComeByWhatTheyThreaten() {
    val pgs = CephMetrics.of(hostDown, "rook-ceph", alone = true)!!.pgs!!
    assertEquals(Triple(128, 117, 52), Triple(pgs.total, pgs.active, pgs.clean))
    assertEquals(
      listOf("inactive" to 11, "down" to 7, "undersized" to 65, "degraded" to 60, "remapped" to 12, "peering" to 4, "recovering" to 3),
      pgs.states.map { it.state to it.count },
    )
    assertEquals(
      listOf(PgThreat.DATA, PgThreat.DATA, PgThreat.MARGIN, PgThreat.MARGIN, PgThreat.WORK, PgThreat.WORK, PgThreat.WORK),
      pgs.states.map { it.threat },
    )
  }

  @Test
  fun aHealthyClusterHasNoStateToShow() {
    val pgs = CephMetrics.pgs(listOf(pg("total", "1", 64), pg("active", "1", 64), pg("clean", "1", 64), pg("scrubbing", "1", 2), pg("degraded", "1", 0)))!!
    assertEquals(emptyList<CephPgState>(), pgs.states)
    assertEquals(64, pgs.clean)
  }

  @Test
  fun withoutATotalThereIsNothingToSay() {
    assertNull(CephMetrics.pgs(listOf(pg("degraded", "1", 4))))
    assertNull(CephMetrics.pgs(emptyList()))
  }

  @Test
  fun osdStatesByNumber() {
    val osds = CephMetrics.of(hostDown, "rook-ceph", alone = true)!!.osds
    assertEquals(mapOf(0 to OsdState(up = true, isIn = true, fill = 0.875), 3 to OsdState(up = false, isIn = false), 4 to OsdState(up = false, isIn = null)), osds)
  }

  @Test
  fun poolsCarryTheirUsageAndTheirOwnPlacementGroups() {
    val pools = CephMetrics.of(hostDown, "rook-ceph", alone = true)!!.pools
    assertEquals(listOf(".mgr", "safe-fast"), pools.map { it.name })
    val pool = pools[1]
    assertEquals(listOf(4.0e12, 9.0e12, 1200000.0, 0.31), listOf(pool.stored, pool.maxAvailable, pool.objects, pool.fill))
    assertEquals(96, pool.pgs?.total)
    assertEquals("inactive" to 11, pool.pgs?.states?.first()?.let { it.state to it.count })
    assertNull(pools[0].stored)
    assertEquals(emptyList<CephPgState>(), pools[0].pgs?.states)
  }

  @Test
  fun recoverySumsThePools() {
    val recovery = CephMetrics.of(hostDown, "rook-ceph", alone = true)!!.recovery!!
    assertEquals(CephRecovery(degraded = 3000, misplaced = 120, unfound = 0, objectsPerSecond = 42.0, bytesPerSecond = 1.5e8), recovery)
    assertFalse(recovery.idle)
    assertTrue(CephRecovery(0, 0, 0, 0.0, 0.0).idle)
  }

  @Test
  fun eachClusterReadsItsOwnSeries() {
    val two = hostDown + listOf(pg("total", "1", 16, "ceph-lab"), pg("active", "1", 16, "ceph-lab"), pg("clean", "1", 16, "ceph-lab"))
    assertEquals(128, CephMetrics.of(two, "rook-ceph", alone = false)!!.pgs!!.total)
    val lab = CephMetrics.of(two, "ceph-lab", alone = false)!!
    assertEquals(16, lab.pgs!!.total)
    assertNull(lab.recovery)
    assertEquals(emptyMap<Int, OsdState>(), lab.osds)
    assertNull(CephMetrics.of(two, "elsewhere", alone = false))
  }

  @Test
  fun aLoneClusterTakesSeriesThatDoNotNameItsNamespace() {
    val unlabelled = listOf(pg("total", "1", 8, namespace = null), pg("active", "1", 8, namespace = null), pg("clean", "1", 8, namespace = null))
    assertEquals(8, CephMetrics.of(unlabelled, "rook-ceph", alone = true)!!.pgs!!.total)
    assertNull(CephMetrics.of(unlabelled, "rook-ceph", alone = false))
    assertNull(CephMetrics.of(emptyList(), "rook-ceph", alone = true))
  }
}
