package casa.nerds.lookout.integrations

/**
 * Why a cluster has no metrics store: how many Services discovery read ([services]), and those of
 * them named after one that it does not know how to ask ([near]), each as a person would give it.
 */
data class MetricsGap(val services: Int, val near: List<GivenService>) {

  companion object {
    /** The [near] Services told, at most. */
    const val MOST = 3

    /** What a Service that answers the Prometheus API has in its name, and what it is asked as. */
    private val NAMES =
      listOf(
        "vmselect" to IntegrationKind.VICTORIA_METRICS,
        "vmsingle" to IntegrationKind.VICTORIA_METRICS,
        "victoria-metrics" to IntegrationKind.VICTORIA_METRICS,
        "mimir" to IntegrationKind.MIMIR,
        "cortex" to IntegrationKind.MIMIR,
        "thanos" to IntegrationKind.PROMETHEUS,
        "prometheus" to IntegrationKind.PROMETHEUS,
      )

    /** The parts of a monitoring stack that answer no query, and what its charts name after it. */
    private val NOT =
      listOf(
        "exporter", "operator", "alertmanager", "pushgateway", "adapter", "webhook", "grafana", "state-metrics", "sidecar", "ruler", "store", "storage", "compact", "receive", "bucket",
        "distributor", "ingester", "insert", "vmagent", "vmalert", "gossip", "memberlist", "cache", "coredns", "kube-dns", "kube-etcd", "kube-proxy", "kube-scheduler", "kube-controller-manager", "kubelet",
      )

    /** The ports these listen on, Thanos on 10902 among them, the likeliest first. */
    private val PORTS = listOf(9090, 10902, 8481, 8429, 8428, 9009, 8080, 80)

    private val TLS = setOf(443, 8443)

    /** Null while [services] were never read, and when a store was [found], on or off: its row tells it. */
    fun of(services: List<ServiceInfo>?, found: List<Integration>?): MetricsGap? {
      if (services == null || found == null || found.any { it.kind in MetricsStores.STORES }) return null
      return MetricsGap(services.size, services.mapNotNull(::near).take(MOST))
    }

    private fun near(service: ServiceInfo): GivenService? {
      val name = service.name
      if (NOT.any { it in name }) return null
      val (part, kind) = NAMES.firstOrNull { it.first in name } ?: return null
      val port = PORTS.firstOrNull { it in service.ports } ?: service.ports.firstOrNull() ?: return null
      val prefix = if (part == "vmselect") "/select/0/prometheus" else if (kind == IntegrationKind.MIMIR) Mimir.PATH_PREFIX else ""
      return GivenService(kind, ServiceRef(service.namespace, name, port, https = port in TLS), prefix)
    }
  }
}
