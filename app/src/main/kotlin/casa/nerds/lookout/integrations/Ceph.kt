package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Whether Ceph counts an OSD as running ([up]) and as holding data ([isIn]); null where the metrics do not say. */
data class OsdState(val up: Boolean? = null, val isIn: Boolean? = null)

/**
 * One OSD of a cluster: `osd.3`, the machine it is on, and the [pod] or else the [deployment]
 * Rook runs it in. [why] is what is wrong with it in a line, null when nothing is; [down] tells
 * an OSD that does not serve from one that is only out or not ready.
 */
data class CephOsd(val id: Int, val node: String?, val deviceClass: String?, val pod: String?, val deployment: String?, val down: Boolean, val why: Txt?) {
  val name: String
    get() = "osd.$id"
}

/** What Lookout works out of the health a Ceph cluster reports, and of the pods Rook runs its OSDs in. */
object Ceph {
  const val GROUP = "ceph.rook.io"

  /** The label Rook puts on the pods and the Deployments of OSDs. */
  const val OSD_SELECTOR = "app=rook-ceph-osd"

  private const val ERROR = "HEALTH_ERR"

  /** Data that cannot be read or written, or that is damaged. */
  private val DATA = setOf("PG_AVAILABILITY", "PG_DAMAGED", "OBJECT_UNFOUND", "OSD_SCRUB_ERRORS", "OSD_FULL", "POOL_FULL", "MDS_ALL_DOWN", "MDS_DAMAGE", "FS_WITH_FAILED_MDS")

  /** Copies or daemons lost, or room running out: the data is served, with less margin. */
  private val MARGIN = setOf("PG_DEGRADED", "OSD_DOWN", "MON_DOWN", "MGR_DOWN", "FS_DEGRADED", "OSD_NEARFULL", "OSD_BACKFILLFULL", "POOL_NEARFULL", "PG_BACKFILL_FULL", "PG_RECOVERY_FULL")

  /** A failure domain (host, rack, zone...) with all its OSDs down. */
  private val DOMAIN_DOWN = Regex("OSD_[A-Z]+_DOWN")

  /** Checks about how the cluster is set up, not about how it runs. */
  private val SETTINGS = setOf("POOL_APP_NOT_ENABLED", "POOL_NO_REDUNDANCY", "MON_MSGR2_NOT_ENABLED", "TELEMETRY_CHANGED")

  /** The phases of a CephCluster with nothing under way: Rook's own cluster, and one it only connects to. */
  private val SETTLED = setOf("Ready", "Connected")

  private val OSD_NAME = Regex("^rook-ceph-osd-(\\d+)(-|$)")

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

  private fun healthRank(health: String?): Int =
    when (health) {
      ERROR -> 0
      "HEALTH_WARN" -> 1
      "HEALTH_OK" -> 3
      else -> 2
    }

  /**
   * When the health of [c] was last checked, when that is too long before [now] to be its health
   * still: more than [STALE] and than [MISSED] checks. The operator writes the time at each check,
   * failed ones included, so it stops with the operator. Null for a health that is fresh, or
   * whose checks are turned off or never tell their time.
   */
  fun uncheckedSince(c: CephCluster, now: Instant): String? {
    val said = c.status.ceph.lastChecked ?: return null
    val check = c.spec.healthCheck.daemonHealth.status
    val at = runCatching { Instant.parse(said) }.getOrNull()
    if (check.disabled || at == null) return null
    val allowed = maxOf(STALE, check.interval?.let(::goDuration)?.multipliedBy(MISSED) ?: STALE)
    return said.takeIf { Duration.between(at, now) > allowed }
  }

  private val STALE = Duration.ofMinutes(10)
  private const val MISSED = 5L

  /** An item for each of [clusters] that does not report HEALTH_OK or that is not checked any more, with the check that threatens the most, and which cluster it is when there are several. */
  fun attention(clusters: List<CephCluster>, now: Instant = Instant.now()): List<AttentionItem.Storage> =
    clusters
      .map { it to uncheckedSince(it, now) }
      .filter { (c, unchecked) -> c.status.ceph.health != null && (c.status.ceph.health != "HEALTH_OK" || unchecked != null) }
      .map { (c, unchecked) ->
        val check = checks(c.status.ceph.details).firstOrNull()?.second?.message
        val which = "${c.metadata.namespace}/${c.metadata.name}".takeIf { clusters.size > 1 }
        AttentionItem.Storage(c.status.ceph.health!!, listOfNotNull(which, check).joinToString(": ").ifEmpty { null }, c.metadata.namespace, c.metadata.name, unchecked)
      }

  /** [clusters] with the one to look at first: errors, warnings, the ones that report no health or whose health is old, then the healthy, each by namespace and name. */
  fun byTrouble(clusters: List<CephCluster>, now: Instant = Instant.now()): List<CephCluster> =
    clusters.sortedWith(compareBy({ c -> healthRank(c.status.ceph.health).let { if (uncheckedSince(c, now) != null) minOf(it, 2) else it } }, { it.metadata.namespace }, { it.metadata.name }))

  /** What a CephCluster says of itself besides its health: its phase and message while it is not settled, else nothing. */
  fun state(status: CephClusterStatus): String? {
    if (status.phase == null || status.phase in SETTLED) return null
    return listOfNotNull(status.phase, status.message?.takeIf { it.isNotBlank() }).joinToString(": ")
  }

  private fun osdId(labels: Map<String, String>, name: String): Int? =
    (labels["ceph-osd-id"] ?: labels["osd"])?.toIntOrNull() ?: OSD_NAME.find(name)?.groupValues?.get(1)?.toIntOrNull()

  /**
   * The OSDs of one cluster, the ones that are down first, then the others with something wrong,
   * then by number. They come from the [pods] and [deployments] Rook labels as OSDs and from the
   * [states] the metrics give. An OSD says why it is down as far as the cluster tells: its node
   * is in [notReady], its pod is going, cannot be placed, fails or has not started, or its
   * Deployment has no pod; and that Ceph marked it out.
   */
  fun osds(pods: List<KubePod>, deployments: List<JsonObject>, notReady: Set<String>, states: Map<Int, OsdState> = emptyMap()): List<CephOsd> {
    val podOf =
      pods
        .mapNotNull { pod -> osdId(pod.metadata.labels, pod.metadata.name)?.let { it to pod } }
        .groupBy({ it.first }, { it.second })
        // A pod on its way out next to its replacement: the one that stays tells the state.
        .mapValues { (_, of) -> of.sortedWith(compareBy({ it.metadata.deletionTimestamp != null }, { it.status.phase != "Running" })).first() }
    val deploymentOf = deployments.mapNotNull { d -> osdId(d.labels("metadata"), d.text("metadata", "name").orEmpty())?.let { it to d } }.toMap()
    return (podOf.keys + deploymentOf.keys + states.keys)
      .map { id ->
        val pod = podOf[id]
        val deployment = deploymentOf[id]
        val state = states[id] ?: OsdState()
        val labels = pod?.metadata?.labels ?: deployment?.labels("spec", "template", "metadata").orEmpty()
        val trouble =
          when {
            pod != null -> podTrouble(pod, notReady)
            deployment == null -> null
            deployment.text("spec", "replicas") == "0" -> txt(R.string.ceph_osd_scaled_down)
            else -> txt(R.string.ceph_osd_no_pod)
          }
        val reported = if (state.up != false || trouble != null) null else txt(if (pod != null) R.string.ceph_osd_down_pod_runs else R.string.ceph_osd_down)
        val out = if (state.isIn == false) txt(R.string.ceph_osd_out) else null
        CephOsd(
          id = id,
          node = pod?.spec?.nodeName ?: deployment?.text("spec", "template", "spec", "nodeSelector", "kubernetes.io/hostname") ?: labels["topology-location-host"],
          deviceClass = labels["device-class"],
          pod = pod?.metadata?.name,
          deployment = deployment?.text("metadata", "name"),
          down = state.up == false || (state.up == null && trouble != null),
          why = joined(" · ", trouble, reported, out),
        )
      }
      .sortedWith(compareBy({ !it.down }, { it.why == null }, { it.id }))
  }

  private fun podTrouble(pod: KubePod, notReady: Set<String>): Txt? {
    val node = pod.spec.nodeName
    val failing = pod.problem
    return when {
      node != null && node in notReady -> txt(R.string.ceph_osd_node_not_ready, node)
      pod.metadata.deletionTimestamp != null -> txt(R.string.ceph_osd_pod_terminating)
      pod.isUnschedulable -> txt(R.string.ceph_osd_not_scheduled) + pod.unschedulableMessage?.let { ": $it" }.orEmpty()
      failing != null -> txt(R.string.ceph_osd_pod_failing, failing)
      pod.status.phase != "Running" -> txt(R.string.ceph_osd_pod_phase, pod.starting ?: pod.status.phase ?: "Unknown")
      pod.status.containerStatuses.any { !it.ready } -> txt(R.string.ceph_osd_pod_not_ready)
      else -> null
    }
  }

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.contentOrNull

  private fun JsonObject.labels(vararg at: String): Map<String, String> =
    (at(*at, "labels") as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
}
