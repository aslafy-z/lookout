package casa.nerds.lookout.integrations

/** What a placement group state puts at risk, the worst first. */
enum class PgThreat {
  /** Data that cannot be read or written, or that is damaged. */
  DATA,

  /** Copies missing, or no room to bring them back: the data is served with less margin. */
  MARGIN,

  /** Work under way that ends by itself: peering, recovery, backfill. */
  WORK,
}

/** How many placement groups are in [state], as the ceph-mgr names it; `inactive` is the ones that are not active. */
data class CephPgState(val state: String, val count: Int, val threat: PgThreat)

/** The placement groups of a cluster or of one pool: how many, how many serve, and the [states] that are not the good one, the worst first. */
data class CephPgs(val total: Int, val active: Int, val clean: Int, val states: List<CephPgState>)

/** What a Ceph pool holds: bytes stored and still free for it, its objects, and how full it is (0 to 1). */
data class CephPoolUsage(val name: String, val stored: Double?, val maxAvailable: Double?, val objects: Double?, val fill: Double?, val pgs: CephPgs?)

/** Objects short of copies, in the wrong place or lost, and how fast recovery brings them back. */
data class CephRecovery(val degraded: Long, val misplaced: Long, val unfound: Long, val objectsPerSecond: Double, val bytesPerSecond: Double) {
  val idle: Boolean
    get() = degraded == 0L && misplaced == 0L && unfound == 0L && objectsPerSecond <= 0.0 && bytesPerSecond <= 0.0
}

/** What the Prometheus module of the ceph-mgr reports for one cluster. */
data class CephMetrics(val pgs: CephPgs?, val osds: Map<Int, OsdState>, val pools: List<CephPoolUsage>, val recovery: CephRecovery?) {

  companion object {
    /** Every series the Ceph screens read, in one query: placement groups and usage per pool, OSD states and fill, recovery. */
    const val QUERY =
      "{__name__=~\"ceph_pg_.+|ceph_osd_up|ceph_osd_in|ceph_osd_stat_bytes|ceph_osd_stat_bytes_used|ceph_pool_metadata|ceph_pool_stored|ceph_pool_max_avail|ceph_pool_objects|ceph_pool_percent_used" +
        "|ceph_pool_recovering_objects_per_sec|ceph_pool_recovering_bytes_per_sec|ceph_num_objects_degraded|ceph_num_objects_misplaced|ceph_num_objects_unfound\"}"

    private const val NAME = "__name__"
    private const val PG = "ceph_pg_"

    private val THREATS: Map<String, PgThreat> =
      listOf("down", "incomplete", "stale", "unknown", "inconsistent", "snaptrim_error", "recovery_unfound", "backfill_unfound", "failed_repair").associateWith { PgThreat.DATA } +
        listOf("degraded", "undersized", "backfill_toofull", "recovery_toofull").associateWith { PgThreat.MARGIN } +
        listOf("peering", "activating", "creating", "peered", "recovering", "recovery_wait", "backfilling", "backfill_wait", "remapped", "repair", "forced_recovery", "forced_backfill").associateWith { PgThreat.WORK }

    /**
     * The metrics of the cluster in [namespace] out of [series], the answer to [QUERY]: its
     * series carry the namespace of the ceph-mgr they were scraped from. A store that labels
     * them otherwise still serves a cluster that is [alone]. Null when no series is its own.
     */
    fun of(series: List<Series>, namespace: String, alone: Boolean): CephMetrics? {
      val own = series.filter { it.labels["namespace"] == namespace }.ifEmpty { if (alone) series else emptyList() }
      if (own.isEmpty()) return null
      val byName = own.groupBy { it.labels[NAME].orEmpty() }
      fun total(name: String): Double? = byName[name]?.mapNotNull(::last)?.takeIf { it.isNotEmpty() }?.sum()

      fun byOsd(name: String): Map<Int, Double> =
        byName[name].orEmpty().mapNotNull { s -> s.labels["ceph_daemon"]?.removePrefix("osd.")?.toIntOrNull()?.let { id -> last(s)?.let { id to it } } }.toMap()
      val room = byOsd("ceph_osd_stat_bytes")
      val used = byOsd("ceph_osd_stat_bytes_used")
      // An OSD that never reported has no room at all.
      fun fill(id: Int): Double? = room[id]?.takeIf { it > 0 }?.let { of -> used[id]?.div(of) }

      val osds =
        (byName["ceph_osd_up"].orEmpty().map { it to true } + byName["ceph_osd_in"].orEmpty().map { it to false })
          .mapNotNull { (s, isUp) ->
            val id = s.labels["ceph_daemon"]?.removePrefix("osd.")?.toIntOrNull() ?: return@mapNotNull null
            val value = last(s) ?: return@mapNotNull null
            Triple(id, isUp, value > 0)
          }
          .groupBy { it.first }
          .mapValues { (id, of) -> OsdState(up = of.firstOrNull { it.second }?.third, isIn = of.firstOrNull { !it.second }?.third, fill = fill(id)) }

      val pgSeries = own.filter { it.labels[NAME].orEmpty().startsWith(PG) }
      val names = byName["ceph_pool_metadata"].orEmpty().mapNotNull { s -> s.labels["pool_id"]?.let { id -> s.labels["name"]?.let { id to it } } }.toMap()
      fun ofPool(name: String, id: String): Double? = byName[name]?.firstOrNull { it.labels["pool_id"] == id }?.let(::last)
      val pools =
        names
          .map { (id, name) ->
            CephPoolUsage(
              name = name,
              stored = ofPool("ceph_pool_stored", id),
              maxAvailable = ofPool("ceph_pool_max_avail", id),
              objects = ofPool("ceph_pool_objects", id),
              fill = ofPool("ceph_pool_percent_used", id),
              pgs = pgs(pgSeries.filter { it.labels["pool_id"] == id }),
            )
          }
          .sortedBy { it.name }

      val recovery =
        if (listOf("ceph_num_objects_degraded", "ceph_num_objects_misplaced", "ceph_num_objects_unfound", "ceph_pool_recovering_objects_per_sec", "ceph_pool_recovering_bytes_per_sec").none { it in byName }) {
          null
        } else {
          CephRecovery(
            degraded = total("ceph_num_objects_degraded")?.toLong() ?: 0,
            misplaced = total("ceph_num_objects_misplaced")?.toLong() ?: 0,
            unfound = total("ceph_num_objects_unfound")?.toLong() ?: 0,
            objectsPerSecond = total("ceph_pool_recovering_objects_per_sec") ?: 0.0,
            bytesPerSecond = total("ceph_pool_recovering_bytes_per_sec") ?: 0.0,
          )
        }
      return CephMetrics(pgs(pgSeries), osds, pools, recovery)
    }

    /**
     * The placement groups [series] count (`ceph_pg_total`, `ceph_pg_active`, one series per
     * state and pool), summed. The states that need no look (clean, scrubbing) are left out,
     * and the ones left come by what they threaten, then by how many they are.
     */
    fun pgs(series: List<Series>): CephPgs? {
      val counts = series.groupBy { it.labels[NAME].orEmpty().removePrefix(PG) }.mapValues { (_, of) -> of.mapNotNull(::last).sum().toInt() }
      val total = counts["total"] ?: return null
      val active = counts["active"] ?: total
      val inactive = listOfNotNull((total - active).takeIf { it > 0 }?.let { CephPgState("inactive", it, PgThreat.DATA) })
      val states = counts.mapNotNull { (state, count) -> THREATS[state]?.takeIf { count > 0 }?.let { CephPgState(state, count, it) } }
      return CephPgs(total, active, counts["clean"] ?: 0, (inactive + states).sortedWith(compareBy({ it.threat }, { -it.count }, { it.state })))
    }

    private fun last(series: Series): Double? = series.points.lastOrNull()?.value
  }
}
