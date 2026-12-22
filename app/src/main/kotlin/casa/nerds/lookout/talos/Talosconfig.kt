package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.kube.ConfigException
import casa.nerds.lookout.kube.ConfigYaml
import casa.nerds.lookout.kube.YamlTree
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json

/** The subset of a talosconfig file that Lookout reads. */
@Serializable
data class Talosconfig(
  val context: String? = null,
  val contexts: Map<String, TalosContext> = emptyMap(),
  /** The file as it was read, for the line of a field a problem names. */
  @Transient val node: YamlTree? = null,
) {

  fun resolve(name: String): ResolvedTalosContext {
    val c = contexts[name] ?: throw TalosconfigException(txt(R.string.kubeconfig_no_context_named, name))
    val entry = ((node as? YamlTree.Mapping)?.get("contexts") as? YamlTree.Mapping)?.get(name) as? YamlTree.Mapping
    if (c.ca == null || c.crt == null || c.key == null) {
      throw TalosconfigException(ConfigYaml.at(ConfigYaml.line(node as? YamlTree.Mapping, "contexts", name), txt(R.string.talosconfig_no_certificate, name)))
    }
    fun pem(value: String, field: String, kind: ConfigYaml.Pem) = ConfigYaml.pem(value, field, name, kind, ConfigYaml.line(entry, field), ::TalosconfigException)
    return ResolvedTalosContext(
      name = name,
      endpoints = c.endpoints,
      nodes = c.nodes,
      caPem = pem(c.ca, "ca", ConfigYaml.Pem.CERTIFICATE),
      certificatePem = pem(c.crt, "crt", ConfigYaml.Pem.CERTIFICATE),
      keyPem = pem(c.key, "key", ConfigYaml.Pem.KEY),
    )
  }

  /**
   * This file without the context [name], as the text to store in its place: the contexts left
   * with what Lookout reads of them, and `context:` when it named another one. Null when [name]
   * was its last context, so nothing is left to store.
   */
  fun without(name: String): String? {
    val left = contexts - name
    if (left.isEmpty()) return null
    // JSON is YAML too, so [parse] reads it back.
    return Json.encodeToString(serializer(), Talosconfig(context.takeIf { it != name }, left))
  }

  companion object {
    fun parse(text: String): Talosconfig {
      val (config, node) = ConfigYaml.read(text, serializer(), ::TalosconfigException)
      return config.copy(node = node)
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

class TalosconfigException(what: Txt, cause: Throwable? = null, fix: Txt? = null, detail: String? = null) : ConfigException(what, cause, fix, detail)
