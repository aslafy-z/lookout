package casa.nerds.lookout.integrations

/** What Lookout works out of the health a Ceph cluster reports. */
object Ceph {

  private const val ERROR = "HEALTH_ERR"

  /** Data that cannot be read or written, or that is damaged. */
  private val DATA = setOf("PG_AVAILABILITY", "PG_DAMAGED", "OBJECT_UNFOUND", "OSD_SCRUB_ERRORS", "OSD_FULL", "POOL_FULL", "MDS_ALL_DOWN", "MDS_DAMAGE", "FS_WITH_FAILED_MDS")

  /** Copies or daemons lost, or room running out: the data is served, with less margin. */
  private val MARGIN = setOf("PG_DEGRADED", "OSD_DOWN", "MON_DOWN", "MGR_DOWN", "FS_DEGRADED", "OSD_NEARFULL", "OSD_BACKFILLFULL", "POOL_NEARFULL", "PG_BACKFILL_FULL", "PG_RECOVERY_FULL")

  /** A failure domain (host, rack, zone...) with all its OSDs down. */
  private val DOMAIN_DOWN = Regex("OSD_[A-Z]+_DOWN")

  /** Checks about how the cluster is set up, not about how it runs. */
  private val SETTINGS = setOf("POOL_APP_NOT_ENABLED", "POOL_NO_REDUNDANCY", "MON_MSGR2_NOT_ENABLED", "TELEMETRY_CHANGED")

  private fun rank(code: String): Int =
    when {
      code in DATA -> 0
      code in MARGIN || DOMAIN_DOWN.matches(code) -> 1
      "SLOW" in code -> 2
      code in SETTINGS || code.startsWith("AUTH_") -> 4
      else -> 3
    }

  /**
   * The health checks of [details] by what they threaten: errors first, then data out of reach,
   * lost copies and daemons down, slow operations, the checks Lookout does not know, and the
   * ones about settings last. Ceph lists them by code, which puts AUTH_ before OSD_DOWN.
   */
  fun checks(details: Map<String, CephCheck>): List<Pair<String, CephCheck>> =
    details.entries.map { it.key to it.value }.sortedWith(compareBy({ if (it.second.severity == ERROR) 0 else 1 }, { rank(it.first) }, { it.first }))
}
