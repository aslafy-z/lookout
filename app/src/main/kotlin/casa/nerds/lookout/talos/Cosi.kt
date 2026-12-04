package casa.nerds.lookout.talos

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** COSI resource types Lookout reads, as namespace and full type name. */
enum class CosiType(val namespace: String, val type: String) {
  DISKS("runtime", "Disks.block.talos.dev"),
  MEMBERS("cluster", "Members.cluster.talos.dev"),
  KUBESPAN_PEERS("kubespan", "KubeSpanPeerStatuses.kubespan.talos.dev"),
}

/** One resource as the Talos API returns it: an id and its spec as YAML. */
data class CosiResource(val id: String, val yamlSpec: String) {
  fun <T> spec(serializer: KSerializer<T>): T = yaml.decodeFromString(serializer, yamlSpec)

  private companion object {
    val yaml = Yaml(configuration = YamlConfiguration(strictMode = false))
  }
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
