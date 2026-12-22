package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ListRefusedException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A Prometheus or an Alertmanager an operator runs, with what its object says of the way to its
 * API: [prefix] goes before every path (empty when it is served at the root), and [https] says
 * whether it serves TLS. [clusterLabels] are the external labels it puts on its alerts that name
 * its cluster ([SharedStore.LABELS]).
 */
@Serializable
data class Operated(val kind: IntegrationKind, val namespace: String, val name: String, val prefix: String = "", val https: Boolean = false, val clusterLabels: Map<String, String> = emptyMap()) {

  /** Whether the pods a Service picks by [selector] are this one's, told by a label its operator puts on them. */
  fun behind(selector: Map<String, String>): Boolean = LABELS.any { selector[it] == name }

  companion object {
    /** The labels that hold the name of the object on the pods of the Prometheus operator, and of the VictoriaMetrics one (the last). */
    private val LABELS = listOf("operator.prometheus.io/name", "prometheus", "alertmanager", "app.kubernetes.io/instance")

    /** The path segments a prefix may hold: it goes into the path of a request as it is. */
    private val PREFIX = Regex("(/[A-Za-z0-9_~-][A-Za-z0-9._~-]*)+")

    private class Kind(val integration: IntegrationKind, val group: String, val kind: String, val plural: String)

    private val KINDS =
      listOf(
        Kind(IntegrationKind.PROMETHEUS, IntegrationPages.PROMETHEUS, "Prometheus", "prometheuses"),
        Kind(IntegrationKind.ALERTMANAGER, IntegrationPages.PROMETHEUS, "Alertmanager", "alertmanagers"),
        Kind(IntegrationKind.ALERTMANAGER, IntegrationPages.VICTORIA_METRICS, "VMAlertmanager", "vmalertmanagers"),
        Kind(IntegrationKind.VMALERT, IntegrationPages.VICTORIA_METRICS, "VMAlert", "vmalerts"),
      )

    /** [obj] as what an operator runs; null when it has no name. */
    fun of(kind: IntegrationKind, obj: JsonObject): Operated? {
      val namespace = obj.at("metadata", "namespace").text() ?: return null
      val name = obj.at("metadata", "name").text() ?: return null
      return Operated(kind, namespace, name, prefix(obj), https(obj), clusterLabels(obj))
    }

    /** What goes before the paths of what [obj] runs; empty for the root, which both operators default to. */
    fun prefix(obj: JsonObject): String = obj.at("spec", "routePrefix").text()?.let(::path).orEmpty()

    /** [typed] as what goes before a path: empty for the root, null when it cannot go into a request as it is. */
    fun path(typed: String): String? = typed.trim('/').let { if (it.isEmpty()) "" else "/$it".takeIf(PREFIX::matches) }

    /** The labels of `spec.externalLabels` that name a cluster; one filled from the environment (`$(NAME)`) says nothing here. */
    private fun clusterLabels(obj: JsonObject): Map<String, String> =
      SharedStore.LABELS.mapNotNull { label -> obj.at("spec", "externalLabels", label).text()?.takeIf { '$' !in it }?.let { label to it } }.toMap()

    /** Whether what [obj] runs serves TLS: `web.tlsConfig` of the Prometheus operator, `webConfig.tls_server_config` of the VictoriaMetrics one. */
    fun https(obj: JsonObject): Boolean = obj.at("spec", "web", "tlsConfig") is JsonObject || obj.at("spec", "webConfig", "tls_server_config") is JsonObject

    /**
     * What the operators of the cluster run, from the [versions] its groups serve. A kind that is
     * not served, or that the credentials may not list, counts for none: its Services are found
     * all the same.
     */
    suspend fun read(kube: KubeClient, versions: Map<String, List<String>>): List<Operated> =
      KINDS.flatMap { k ->
        val listed =
          try {
            IntegrationReads.listed(kube, { group, kind -> versions[group]?.let { KnownVersions.pick(group, kind, it) } }, k.group, k.kind, k.plural)
          } catch (_: ListRefusedException) {
            emptyList()
          } catch (e: KubeApiException) {
            if (e.code == 404) emptyList() else throw e
          }
        listed.mapNotNull { of(k.integration, it) }
      }

    private fun JsonObject.at(vararg keys: String): JsonElement? = keys.fold(this as JsonElement?) { e, key -> (e as? JsonObject)?.get(key) }

    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull?.ifEmpty { null }
  }
}
