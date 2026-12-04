package casa.nerds.lookout.talos

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import java.util.Base64
import kotlinx.serialization.Serializable

/** The subset of a talosconfig file that Lookout reads. */
@Serializable
data class Talosconfig(val context: String? = null, val contexts: Map<String, TalosContext> = emptyMap()) {

  fun resolve(name: String): ResolvedTalosContext {
    val c = contexts[name] ?: throw TalosconfigException("No context named \"$name\"")
    if (c.endpoints.isEmpty()) throw TalosconfigException("Context \"$name\" lists no endpoint")
    if (c.ca == null || c.crt == null || c.key == null) {
      throw TalosconfigException("Context \"$name\" has no client certificate; Lookout needs ca, crt and key")
    }
    return ResolvedTalosContext(
      name = name,
      endpoints = c.endpoints,
      nodes = c.nodes,
      caPem = decode(c.ca),
      certificatePem = decode(c.crt),
      keyPem = decode(c.key),
    )
  }

  companion object {
    private val yaml = Yaml(configuration = YamlConfiguration(strictMode = false))

    fun parse(text: String): Talosconfig =
      try {
        yaml.decodeFromString(serializer(), text)
      } catch (e: Exception) {
        throw TalosconfigException("Not a readable talosconfig: ${e.message}", e)
      }

    private fun decode(base64: String): String =
      try {
        Base64.getMimeDecoder().decode(base64).decodeToString()
      } catch (e: IllegalArgumentException) {
        throw TalosconfigException("Embedded certificate or key is not valid base64", e)
      }
  }
}

@Serializable
data class TalosContext(
  val endpoints: List<String> = emptyList(),
  val nodes: List<String> = emptyList(),
  val ca: String? = null,
  val crt: String? = null,
  val key: String? = null,
)

data class ResolvedTalosContext(
  val name: String,
  val endpoints: List<String>,
  val nodes: List<String>,
  val caPem: String,
  val certificatePem: String,
  val keyPem: String,
) {
  override fun toString() = "ResolvedTalosContext(name=$name, endpoints=$endpoints, nodes=$nodes, <keys redacted>)"
}

class TalosconfigException(message: String, cause: Throwable? = null) : Exception(message, cause)
