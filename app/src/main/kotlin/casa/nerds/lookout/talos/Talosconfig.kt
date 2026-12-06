package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import java.util.Base64
import kotlinx.serialization.Serializable

/** The subset of a talosconfig file that Lookout reads. */
@Serializable
data class Talosconfig(val context: String? = null, val contexts: Map<String, TalosContext> = emptyMap()) {

  fun resolve(name: String): ResolvedTalosContext {
    val c = contexts[name] ?: throw TalosconfigException(txt(R.string.kubeconfig_no_context_named, name))
    if (c.ca == null || c.crt == null || c.key == null) {
      throw TalosconfigException(txt(R.string.talosconfig_no_certificate, name))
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
        throw TalosconfigException(txt(R.string.talosconfig_unreadable, e.message.orEmpty()), e)
      }

    private fun decode(base64: String): String =
      try {
        Base64.getMimeDecoder().decode(base64).decodeToString()
      } catch (e: IllegalArgumentException) {
        throw TalosconfigException(txt(R.string.kubeconfig_bad_base64), e)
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
  /**
   * With no endpoint listed (talosctl then wants `-e`), the host of the paired cluster's
   * Kubernetes API [server]: on Talos it is a control plane, whose apid answers on 50000.
   */
  fun withEndpointFrom(server: String?): ResolvedTalosContext {
    if (endpoints.isNotEmpty()) return this
    val host = server?.let { runCatching { java.net.URI(it).host?.trim('[', ']') }.getOrNull() } ?: return this
    return copy(endpoints = listOf(host))
  }

  override fun toString() = "ResolvedTalosContext(name=$name, endpoints=$endpoints, nodes=$nodes, <keys redacted>)"
}

class TalosconfigException(txt: Txt, cause: Throwable? = null) : TxtException(txt, cause)
