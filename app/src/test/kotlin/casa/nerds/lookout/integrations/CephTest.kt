package casa.nerds.lookout.integrations

import org.junit.Assert.assertEquals
import org.junit.Test

class CephTest {

  private fun warn(message: String) = CephCheck(message, "HEALTH_WARN")

  /** The checks of a cluster that lost a host, as Rook writes them in the CephCluster status: by code. */
  private val hostDown =
    mapOf(
      "AUTH_INSECURE_CLIENT_KEY_TYPE" to warn("7 auth client entities with insecure key types"),
      "AUTH_INSECURE_KEYS_ALLOWED" to warn("Monitors are configured to allow auth using insecure key types"),
      "BLUESTORE_SLOW_OP_ALERT" to warn("2 OSD(s) experiencing slow operations in BlueStore"),
      "OSD_DOWN" to warn("5 osds down"),
      "OSD_HOST_DOWN" to warn("1 host (5 osds) down"),
      "OSD_ZONE_DOWN" to warn("1 zone (5 osds) down"),
      "PG_AVAILABILITY" to warn("Reduced data availability: 11 pgs inactive"),
      "PG_DEGRADED" to warn("Degraded data redundancy: 3000/6000 objects degraded (50.000%), 700 pgs degraded, 720 pgs undersized"),
      "SLOW_OPS" to warn("1 slow ops, oldest one blocked for 4000 sec, osd.3 has slow ops"),
    )

  @Test
  fun checksComeByWhatTheyThreaten() {
    assertEquals(
      listOf("PG_AVAILABILITY", "OSD_DOWN", "OSD_HOST_DOWN", "OSD_ZONE_DOWN", "PG_DEGRADED", "BLUESTORE_SLOW_OP_ALERT", "SLOW_OPS", "AUTH_INSECURE_CLIENT_KEY_TYPE", "AUTH_INSECURE_KEYS_ALLOWED"),
      Ceph.checks(hostDown).map { it.first },
    )
    assertEquals("Reduced data availability: 11 pgs inactive", Ceph.checks(hostDown).first().second.message)
  }

  @Test
  fun anErrorComesBeforeEveryWarning() {
    val checks = Ceph.checks(hostDown + ("MON_CLOCK_SKEW" to CephCheck("clock skew detected on mon.b", "HEALTH_ERR")))
    assertEquals("MON_CLOCK_SKEW", checks.first().first)
  }

  @Test
  fun aCheckLookoutDoesNotKnowComesBeforeSettings() {
    val checks = Ceph.checks(mapOf("POOL_APP_NOT_ENABLED" to warn("1 pool(s) do not have an application enabled"), "RECENT_CRASH" to warn("2 daemons have recently crashed")))
    assertEquals(listOf("RECENT_CRASH", "POOL_APP_NOT_ENABLED"), checks.map { it.first })
  }

  @Test
  fun noCheckGivesNone() {
    assertEquals(emptyList<Pair<String, CephCheck>>(), Ceph.checks(emptyMap()))
  }
}
