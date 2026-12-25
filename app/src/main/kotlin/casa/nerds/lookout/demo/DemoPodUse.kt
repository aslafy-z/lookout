package casa.nerds.lookout.demo

import casa.nerds.lookout.kube.NodeUsageParse
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A pod in a kubelet's summary, from what the metrics server measured of it. */
internal object DemoPodUse {
  private const val MIB = 1024L * 1024
  private const val NANO = 1e9

  /** The most a pod of the demo holds on its machine's disk, in MiB. */
  private const val DISK = 700

  /** The pods of the demo that wait for a disk, by how their name starts: the share of the time they do. */
  private val WAITS = mapOf("pg-main-" to 31.4, "immich-server-" to 16.8)

  /** What a machine waits for a disk, of what the pod that does the most waits. */
  private const val OF_MACHINE = 0.7

  fun of(metrics: JsonObject): JsonObject = buildJsonObject {
    val containers = metrics.list("containers")
    val name = metrics.at("metadata", "name")?.text().orEmpty()
    putJsonObject("podRef") {
      put("name", name)
      put("namespace", metrics.at("metadata", "namespace")?.text().orEmpty())
    }
    putJsonObject("cpu") { put("usageNanoCores", containers.sumOf { c -> c.at("usage", "cpu")?.text()?.let(NodeUsageParse::cores) ?: 0.0 }.let { (it * NANO).toLong() }) }
    putJsonObject("memory") { put("workingSetBytes", containers.sumOf { c -> c.at("usage", "memory")?.text()?.let(NodeUsageParse::bytes) ?: 0.0 }.toLong()) }
    // The metrics server says nothing of the disk: the same amount for a name at every read.
    putJsonObject("ephemeral-storage") { put("usedBytes", (name.hashCode().mod(DISK) + 1) * MIB) }
    put("io", stalled(waits(name)))
  }

  /** What the machine that runs [pods] waits for its disk. */
  fun machine(pods: Collection<String>): JsonElement = stalled((pods.maxOfOrNull(::waits) ?: 0.0) * OF_MACHINE)

  /** The share of the time [pod] waits for its disk. */
  fun waits(pod: String): Double = WAITS.entries.firstOrNull { pod.startsWith(it.key) }?.value ?: 0.0

  private fun stalled(share: Double): JsonObject = buildJsonObject { putJsonObject("psi") { putJsonObject("some") { put("avg300", share) } } }
}
