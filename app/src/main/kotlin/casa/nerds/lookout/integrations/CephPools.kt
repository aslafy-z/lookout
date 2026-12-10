package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.talos.TalosValues
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The Rook kinds that hold data in pools, each with the plural the API lists it under. */
enum class CephPoolKind(val kind: String, val plural: String) {
  BLOCK("CephBlockPool", "cephblockpools"),
  FILESYSTEM("CephFilesystem", "cephfilesystems"),
  OBJECT_STORE("CephObjectStore", "cephobjectstores");

  companion object {
    fun of(kind: String): CephPoolKind? = entries.firstOrNull { it.kind == kind }
  }
}

/**
 * A block pool, filesystem or object store in a list: its [phase] as Rook writes it, and its
 * layout in a line. [cephName] is the name its pool has in Ceph when it is a block pool.
 */
data class CephPoolRow(val kind: CephPoolKind, val namespace: String, val name: String, val phase: String?, val summary: Txt?, val cephName: String = name) {
  /** Whether Rook reports a phase that is not a settled one. */
  val troubled: Boolean
    get() = phase != null && !CephPools.settled(phase)
}

/** What a CephBlockPool, a CephFilesystem or a CephObjectStore says, read from its JSON. */
object CephPools {

  /** The phases with nothing under way and nothing failed: Rook's own objects, and the ones of a cluster it only connects to. */
  fun settled(phase: String?): Boolean = phase == "Ready" || phase == "Connected"

  /** The objects of [kind] in [list] that belong to the cluster of [namespace], the troubled ones first, then by name. */
  fun rows(kind: CephPoolKind, list: JsonObject, namespace: String): List<CephPoolRow> =
    (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { row(kind, it) }.filter { it.namespace == namespace }.sortedWith(compareBy({ !it.troubled }, { it.name }))

  fun row(kind: CephPoolKind, obj: JsonObject): CephPoolRow {
    val spec = obj.at("spec")
    val summary =
      when (kind) {
        CephPoolKind.BLOCK -> layout(spec)
        CephPoolKind.FILESYSTEM -> joined(" · ", spec.list("dataPools").size.takeIf { it > 0 }?.let { plural(R.plurals.ceph_data_pools, it, it) }, servers(spec))
        CephPoolKind.OBJECT_STORE -> joined(" · ", layout(spec?.at("dataPool")), gateways(spec))
      }
    return CephPoolRow(kind, obj.text("metadata", "namespace").orEmpty(), obj.text("metadata", "name").orEmpty(), obj.text("status", "phase"), summary, cephName(obj))
  }

  /**
   * The designed part of the page of a block pool, filesystem or object store: its phase as the
   * headline, what Rook says is wrong while it is not settled, and its spec as labelled rows.
   * Its conditions are the ones every object page lists.
   */
  fun page(kind: CephPoolKind, obj: JsonObject): KindPage {
    val spec = obj.at("spec")
    val status = obj.at("status")
    val phase = status?.text("phase")
    val conditions = status.list("conditions")
    val rows =
      when (kind) {
        CephPoolKind.BLOCK -> poolRows(spec) + listOfNotNull(spec?.text("name")?.takeIf { it != obj.text("metadata", "name") }?.let { txt(R.string.ceph_label_ceph_pool) to raw(it) })
        CephPoolKind.FILESYSTEM ->
          listOfNotNull(layout(spec?.at("metadataPool"))?.let { txt(R.string.ceph_label_metadata_pool) to it }) +
            spec.list("dataPools").mapNotNull { pool ->
              val label = pool.text("name")?.let { txt(R.string.ceph_label_data_pool_named, it) } ?: txt(R.string.ceph_label_data_pool)
              layout(pool)?.let { label to it }
            } +
            listOfNotNull(servers(spec, standby = true)?.let { txt(R.string.ceph_label_metadata_servers) to it })
        CephPoolKind.OBJECT_STORE ->
          listOfNotNull(
            layout(spec?.at("metadataPool"))?.let { txt(R.string.ceph_label_metadata_pool) to it },
            layout(spec?.at("dataPool"))?.let { txt(R.string.ceph_label_data_pool) to it },
            joined(" · ", gateways(spec), spec?.text("gateway", "port")?.let { txt(R.string.ceph_port, it) }, spec?.text("gateway", "securePort")?.let { txt(R.string.ceph_secure_port, it) })?.let {
              txt(R.string.ceph_label_gateway) to it
            },
            endpoints(status).takeIf { it.isNotEmpty() }?.let { txt(R.string.ceph_label_endpoints) to raw(it.joinToString("\n")) },
          )
      }
    val troubled = phase != null && !settled(phase)
    val failure = conditions.firstOrNull { it.text("type") == "Failure" && it.text("status") == "True" } ?: conditions.lastOrNull { !it.text("message").isNullOrEmpty() }
    val said = failure?.let { c -> listOfNotNull(c.text("reason")?.takeIf { it.isNotEmpty() }, c.text("message")?.takeIf { it.isNotEmpty() }).joinToString(": ") }
    val problem = if (!troubled) null else (status.text("message")?.takeIf { it.isNotBlank() } ?: said?.takeIf { it.isNotEmpty() })?.let(::raw)
    // A phase on its way (Progressing) asks for a look, as the pill of its row says; Failure is broken through its problem.
    return KindPage(rows = rows, headline = phase?.let(::raw), problem = problem, health = PageHealth.WARN.takeIf { troubled && phase != "Failure" })
  }

  /** How a pool keeps its data: "3 replicas", or "Erasure coding 2+1" for two data chunks and one coding chunk. */
  fun replication(pool: JsonElement?): Txt? {
    val data = pool?.text("erasureCoded", "dataChunks")?.toIntOrNull() ?: 0
    val coding = pool?.text("erasureCoded", "codingChunks")?.toIntOrNull() ?: 0
    if (data > 0) return txt(R.string.ceph_erasure_coding, data, coding)
    return pool?.text("replicated", "size")?.toIntOrNull()?.let { plural(R.plurals.ceph_replicas, it, it) }
  }

  /** A pool in a line: how it keeps its data, the failure domain its copies are spread over, and its device class. */
  private fun layout(pool: JsonElement?): Txt? = joined(" · ", replication(pool), pool?.text("failureDomain")?.let(::raw), pool?.text("deviceClass")?.let(::raw))

  private fun poolRows(pool: JsonElement?): List<Pair<Txt, Txt>> {
    val parameters = (pool?.at("parameters") as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
    val quota =
      joined(
        " · ",
        (pool?.text("quotas", "maxSize") ?: pool?.text("quotas", "maxBytes")?.toLongOrNull()?.takeIf { it > 0 }?.let(TalosValues::bytes))?.let(::raw),
        pool?.text("quotas", "maxObjects")?.toIntOrNull()?.takeIf { it > 0 }?.let { plural(R.plurals.ceph_objects, it, it) },
      )
    val mirroring = pool?.takeIf { it.text("mirroring", "enabled") == "true" }?.let { it.text("mirroring", "mode") ?: "enabled" }
    val others = parameters.filterKeys { it != COMPRESSION }.entries.joinToString(", ") { "${it.key}=${it.value}" }
    return listOfNotNull(
      replication(pool)?.let { txt(R.string.ceph_label_replication) to it },
      pool?.text("failureDomain")?.let { txt(R.string.ceph_label_failure_domain) to raw(it) },
      pool?.text("deviceClass")?.let { txt(R.string.ceph_label_device_class) to raw(it) },
      pool?.text("crushRoot")?.let { txt(R.string.ceph_label_crush_root) to raw(it) },
      quota?.let { txt(R.string.ceph_label_quota) to it },
      parameters[COMPRESSION]?.let { txt(R.string.ceph_label_compression) to raw(it) },
      mirroring?.let { txt(R.string.ceph_label_mirroring) to raw(it) },
      others.takeIf { it.isNotEmpty() }?.let { txt(R.string.ceph_label_parameters) to raw(it) },
    )
  }

  private const val COMPRESSION = "compression_mode"

  private fun servers(spec: JsonElement?, standby: Boolean = false): Txt? {
    val active = spec?.text("metadataServer", "activeCount")?.toIntOrNull() ?: return null
    return joined(" · ", plural(R.plurals.ceph_mds_active, active, active), if (standby && spec.text("metadataServer", "activeStandby") == "true") txt(R.string.ceph_mds_standby) else null)
  }

  private fun gateways(spec: JsonElement?): Txt? = spec?.text("gateway", "instances")?.toIntOrNull()?.let { plural(R.plurals.ceph_gateways, it, it) }

  private fun endpoints(status: JsonElement?): List<String> {
    val listed = (status.list("endpoints", "insecure") + status.list("endpoints", "secure")).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    return listed.ifEmpty { listOfNotNull(status?.text("info", "endpoint"), status?.text("info", "secureEndpoint")) }
  }

  /** The name the pool of a CephBlockPool has in Ceph: `spec.name` for the built-in ones (`.mgr`), else its own. */
  private fun cephName(obj: JsonObject): String = obj.text("spec", "name") ?: obj.text("metadata", "name").orEmpty()

  /**
   * Whether the Ceph pool named [pool] holds the data of [row]: the pool of a block pool, the
   * `<name>-` pools Rook creates for a filesystem, the `<name>.rgw.` ones of an object store.
   */
  fun holds(row: CephPoolRow, pool: String): Boolean =
    when (row.kind) {
      CephPoolKind.BLOCK -> pool == row.cephName
      CephPoolKind.FILESYSTEM -> pool.startsWith("${row.name}-")
      CephPoolKind.OBJECT_STORE -> pool.startsWith("${row.name}.rgw.")
    }

  /**
   * The names of the StorageClasses in [classes] that provision from [obj]: the RBD classes that
   * name a block pool as `pool` or `dataPool`, the CephFS ones that name a filesystem, the bucket
   * ones that name an object store. A class that names another cluster (`clusterID`, the
   * namespace of its CephCluster) is not one of them.
   */
  fun storageClasses(kind: CephPoolKind, obj: JsonObject, classes: List<JsonObject>): List<String> {
    val name = obj.text("metadata", "name").orEmpty()
    val namespace = obj.text("metadata", "namespace")
    return classes
      .filter { c ->
        val provisioner = c.text("provisioner").orEmpty()
        fun parameter(key: String) = c.text("parameters", key)
        when (kind) {
          CephPoolKind.BLOCK -> provisioner.endsWith("rbd.csi.ceph.com") && cephName(obj) in listOf(parameter("pool"), parameter("dataPool")) && parameter("clusterID") in listOf(null, namespace)
          CephPoolKind.FILESYSTEM -> provisioner.endsWith("cephfs.csi.ceph.com") && parameter("fsName") == name && parameter("clusterID") in listOf(null, namespace)
          CephPoolKind.OBJECT_STORE -> provisioner.endsWith("ceph.rook.io/bucket") && parameter("objectStoreName") == name && parameter("objectStoreNamespace") in listOf(null, namespace)
        }
      }
      .mapNotNull { it.text("metadata", "name") }
      .sorted()
  }

  private fun JsonElement?.list(vararg keys: String): List<JsonElement> = (this?.at(*keys) as? JsonArray).orEmpty()

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.contentOrNull
}
