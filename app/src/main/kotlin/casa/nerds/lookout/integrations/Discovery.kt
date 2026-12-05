package casa.nerds.lookout.integrations

import kotlinx.serialization.Serializable

/** What an integration adds to the app. */
enum class IntegrationKind(val title: String, val section: String) {
  VICTORIA_METRICS("VictoriaMetrics", "Metrics"),
  PROMETHEUS("Prometheus", "Metrics"),
  ALERTMANAGER("Alertmanager", "Alerts"),
  VMALERT("vmalert", "Alerts"),
  ARGO_CD("Argo CD", "GitOps"),
  FLUX("Flux", "GitOps"),
  ROOK_CEPH("Rook Ceph", "Operators"),
  CERT_MANAGER("cert-manager", "Operators"),
  CLOUDNATIVE_PG("CloudNativePG", "Operators"),
  GATEWAY_API("Gateway API", "Operators"),
  TALOS("Talos Linux", "Machines");

  /** Whether turning it off changes what the app shows; the others are only told as found. */
  val switchable: Boolean
    get() = this == VICTORIA_METRICS || this == PROMETHEUS || this == ALERTMANAGER || this == ARGO_CD || this == ROOK_CEPH
}

/**
 * A found integration. [service] is the in-cluster service reached through the API server
 * proxy, as namespace/name:port; [pathPrefix] is what to put before API paths behind it.
 */
data class Integration(val kind: IntegrationKind, val detail: String, val service: ServiceRef? = null, val pathPrefix: String = "") {
  val id: String
    get() = kind.name + (service?.let { "@" + it.toString() } ?: "")
}

data class ServiceRef(val namespace: String, val name: String, val port: Int) {
  override fun toString() = "$namespace/$name:$port"

  /** The API server proxy path to this service, with an optional path behind it. */
  fun proxyPath(path: String = "") = "/api/v1/namespaces/$namespace/services/$name:$port/proxy$path"
}

@Serializable data class ServiceInfo(val namespace: String, val name: String, val ports: List<Int>)

object Discovery {

  /** Integrations told apart by the API groups the cluster serves. */
  private val groups =
    listOf(
      "argoproj.io" to IntegrationKind.ARGO_CD,
      "kustomize.toolkit.fluxcd.io" to IntegrationKind.FLUX,
      "ceph.rook.io" to IntegrationKind.ROOK_CEPH,
      "cert-manager.io" to IntegrationKind.CERT_MANAGER,
      "postgresql.cnpg.io" to IntegrationKind.CLOUDNATIVE_PG,
      "gateway.networking.k8s.io" to IntegrationKind.GATEWAY_API,
    )

  /** Talos, when the kubelets report it as their OS image (`Talos (v1.14.7)`). */
  fun fromNodes(osImages: List<String>): List<Integration> {
    val talos = osImages.filter { it.startsWith("Talos") }
    if (talos.isEmpty()) return emptyList()
    val versions = talos.map { it.removePrefix("Talos").trim().trim('(', ')') }.distinct().sorted()
    return listOf(Integration(IntegrationKind.TALOS, "${talos.size} of ${osImages.size} machines run Talos ${versions.joinToString()}"))
  }

  fun fromGroups(served: Set<String>): List<Integration> =
    groups.filter { it.first in served }.map { (group, kind) -> Integration(kind, group) }

  /**
   * Integrations reached over HTTP, told apart by service names: the defaults of the
   * VictoriaMetrics operator, kube-prometheus-stack and the plain charts.
   */
  fun fromServices(services: List<ServiceInfo>): List<Integration> {
    val found = mutableListOf<Integration>()
    for (s in services) {
      val n = s.name
      fun port(p: Int) = if (p in s.ports) p else null
      when {
        n.startsWith("vmselect-") -> port(8481)?.let { found += Integration(IntegrationKind.VICTORIA_METRICS, "cluster", ServiceRef(s.namespace, n, it), "/select/0/prometheus") }
        n.startsWith("vmsingle-") -> port(8429)?.let { found += Integration(IntegrationKind.VICTORIA_METRICS, "single node", ServiceRef(s.namespace, n, it)) }
        n == "prometheus-operated" || (n.contains("prometheus") && !n.contains("node-exporter") && !n.contains("operator") && 9090 in s.ports) ->
          port(9090)?.let { found += Integration(IntegrationKind.PROMETHEUS, "", ServiceRef(s.namespace, n, it)) }
        n.startsWith("vmalertmanager-") || n == "alertmanager-operated" || (n.contains("alertmanager") && 9093 in s.ports) ->
          port(9093)?.let { found += Integration(IntegrationKind.ALERTMANAGER, "", ServiceRef(s.namespace, n, it)) }
        n.startsWith("vmalert-") -> port(8080)?.let { found += Integration(IntegrationKind.VMALERT, "", ServiceRef(s.namespace, n, it)) }
      }
    }
    // Operators often publish the same backend twice (a headless "-operated" and a named one).
    return found.distinctBy { it.kind to it.service?.namespace }.sortedBy { it.kind.ordinal }
  }
}
