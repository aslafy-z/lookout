package casa.nerds.lookout.talos

import casa.nerds.lookout.kube.YamlTree
import casa.nerds.lookout.kube.YamlWrite
import java.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

/** COSI resource types Lookout reads, as namespace and full type name. */
enum class CosiType(val namespace: String, val type: String) {
  DISKS("runtime", "Disks.block.talos.dev"),
  MEMBERS("cluster", "Members.cluster.talos.dev"),
  KUBESPAN_PEERS("kubespan", "KubeSpanPeerStatuses.kubespan.talos.dev"),
}

/** One resource as the Talos API returns it: its metadata and its spec as YAML. */
data class CosiResource(
  val id: String,
  val yamlSpec: String,
  val namespace: String = "",
  val type: String = "",
  val version: String = "",
  val owner: String = "",
  val phase: String = "",
  val created: Instant? = null,
  val updated: Instant? = null,
  val labels: Map<String, String> = emptyMap(),
  val annotations: Map<String, String> = emptyMap(),
) {
  /** Whether the machine put `REDACTED` in place of the values the role of the talosconfig may not see. */
  val redacted: Boolean
    get() = annotations["talos.dev/redacted"] == "true"

  fun <T> spec(serializer: KSerializer<T>): T = YamlTree.decode(yamlSpec, serializer).first

  /** The spec as a tree, for reading any field by its path; null when the server sent no YAML. */
  fun specTree(): YamlTree? = runCatching { YamlTree.parse(yamlSpec) }.getOrNull()

  /** The metadata as `talosctl get -o yaml` lays it out, without the spec. */
  fun metadataYaml(): String = buildString {
    append("metadata:\n")
    fun line(key: String, value: String) {
      if (value.isNotEmpty()) append("    $key: $value\n")
    }
    line("namespace", namespace)
    line("type", type)
    line("id", id)
    line("version", version)
    line("owner", owner)
    line("phase", phase)
    line("created", created?.toString().orEmpty())
    line("updated", updated?.toString().orEmpty())
    for ((name, values) in listOf("labels" to labels, "annotations" to annotations)) {
      if (values.isEmpty()) continue
      append("    $name:\n")
      values.toSortedMap().forEach { (k, v) -> append("        $k: ${YamlWrite.scalar(JsonPrimitive(v))}\n") }
    }
  }

  /** The spec under a `spec:` key, indented as the server wrote it. */
  fun specYaml(): String =
    if (yamlSpec.isBlank()) "spec: {}\n" else "spec:\n" + yamlSpec.trimEnd().lines().joinToString("\n") { if (it.isEmpty()) it else "    $it" } + "\n"
}

@Serializable
data class DiskSpec(
  @SerialName("dev_path") val devPath: String = "",
  val size: Long = 0,
  @SerialName("pretty_size") val prettySize: String = "",
  val model: String? = null,
  val transport: String? = null,
  val rotational: Boolean = false,
  val readonly: Boolean = false,
) {
  /** Real drives have a transport; loop, rbd and nbd devices do not. */
  val physical: Boolean
    get() = !transport.isNullOrEmpty() && !readonly
}

@Serializable
data class MemberSpec(
  val nodeId: String = "",
  val addresses: List<String> = emptyList(),
  val hostname: String = "",
  val machineType: String = "",
  val operatingSystem: String = "",
)

@Serializable
data class KubeSpanPeerSpec(
  val endpoint: String = "",
  val label: String = "",
  val state: String = "",
  val receiveBytes: Long = 0,
  val transmitBytes: Long = 0,
  val lastHandshakeTime: String? = null,
)
