package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ClusterAutoscaler
import casa.nerds.lookout.kube.CrossplanePages
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.Karpenter
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.VeleroPages
import casa.nerds.lookout.kube.KopiurPages
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.Serializable

/** What an integration adds to the app. */
enum class IntegrationKind(val title: String) {
  VICTORIA_METRICS("VictoriaMetrics"),
  MIMIR("Mimir"),
  PROMETHEUS("Prometheus"),
  VICTORIA_LOGS("VictoriaLogs"),
  LOKI("Loki"),
  ALERTMANAGER("Alertmanager"),
  VMALERT("vmalert"),
  ARGO_CD("Argo CD"),
  FLUX("Flux"),
  HELM("Helm"),
  ROOK_CEPH("Rook Ceph"),
  CROSSPLANE("Crossplane"),
  CERT_MANAGER("cert-manager"),
  CLOUDNATIVE_PG("CloudNativePG"),
  GATEWAY_API("Gateway API"),
  VELERO("Velero"),
  KOPIUR("Kopiur"),
  KARPENTER("Karpenter"),
  CLUSTER_AUTOSCALER("Cluster Autoscaler"),
  VERTICAL_POD_AUTOSCALER("Vertical Pod Autoscaler"),
  PROMETHEUS_OPERATOR("Prometheus operator"),
  VM_OPERATOR("VictoriaMetrics operator"),
  TALOS("Talos Linux");

  /** Whether turning it off changes what the app shows; the others are only told as found. */
  val switchable: Boolean
    get() = this == VICTORIA_METRICS || this == MIMIR || this == PROMETHEUS || this == VICTORIA_LOGS || this == LOKI || this == ALERTMANAGER || this == ARGO_CD || this == ROOK_CEPH || this == HELM
}

/**
 * A found integration. [detail] tells how it was told apart or how it is installed. [service] is the in-cluster service reached through the API server
 * proxy, as namespace/name:port; [namespace] is where an integration found by an object keeps
 * it (the status of Cluster Autoscaler); [pathPrefix] is what to put before API paths behind it, and
 * [headers] go with every request to it (the tenant of a Mimir). [unread] says Lookout cannot
 * use it: the credentials cannot read what would tell whether it is there, or the cluster serves
 * its kinds only at versions Lookout does not know. It adds nothing to the app, and [detail] says why.
 */
data class Integration(
  val kind: IntegrationKind,
  val detail: Txt,
  val service: ServiceRef? = null,
  val pathPrefix: String = "",
  val headers: Map<String, String> = emptyMap(),
  val unread: Boolean = false,
  val namespace: String? = null,
) {
  val id: String
    get() = kind.name + (service?.let { "@" + it.toString() } ?: "")
}

data class ServiceRef(val namespace: String, val name: String, val port: Int) {
  override fun toString() = "$namespace/$name:$port"

  /** The API server proxy path to this service, with an optional path behind it. */
  fun proxyPath(path: String = "") = "/api/v1/namespaces/$namespace/services/$name:$port/proxy$path"
}

/** A Service as discovery keeps it; [labels] are its `app.kubernetes.io/` ones, which name what a chart installed. */
@Serializable data class ServiceInfo(val namespace: String, val name: String, val ports: List<Int>, val labels: Map<String, String> = emptyMap())

object Discovery {

  /** Integrations told apart by the API groups the cluster serves. */
  private val groups =
    listOf(
      "argoproj.io" to IntegrationKind.ARGO_CD,
      "kustomize.toolkit.fluxcd.io" to IntegrationKind.FLUX,
      "ceph.rook.io" to IntegrationKind.ROOK_CEPH,
      CrossplanePages.API to IntegrationKind.CROSSPLANE,
      "cert-manager.io" to IntegrationKind.CERT_MANAGER,
      "postgresql.cnpg.io" to IntegrationKind.CLOUDNATIVE_PG,
      "gateway.networking.k8s.io" to IntegrationKind.GATEWAY_API,
      VeleroPages.GROUP to IntegrationKind.VELERO,
      KopiurPages.GROUP to IntegrationKind.KOPIUR,
      Karpenter.GROUP to IntegrationKind.KARPENTER,
      "autoscaling.k8s.io" to IntegrationKind.VERTICAL_POD_AUTOSCALER,
      "monitoring.coreos.com" to IntegrationKind.PROMETHEUS_OPERATOR,
      "operator.victoriametrics.com" to IntegrationKind.VM_OPERATOR,
    )

  /** Talos, when the kubelets report it as their OS image (`Talos (v1.14.7)`). */
  fun fromNodes(osImages: List<String>): List<Integration> {
    val talos = osImages.filter { it.startsWith("Talos") }
    if (talos.isEmpty()) return emptyList()
    val versions = talos.map { it.removePrefix("Talos").trim().trim('(', ')') }.distinct().sorted()
    return listOf(Integration(IntegrationKind.TALOS, txt(R.string.integration_talos_machines, talos.size, osImages.size, versions.joinToString())))
  }

  /**
   * Helm, when the cluster holds the objects it stores releases in, told by their label. Where
   * the Secrets, its default storage, cannot be listed, it is listed as unread: its releases
   * may be there.
   */
  fun fromHelm(seen: HelmSeen?): List<Integration> =
    when (seen) {
      HelmSeen.FOUND -> listOf(Integration(IntegrationKind.HELM, raw(Helm.SELECTOR)))
      HelmSeen.DENIED -> listOf(Integration(IntegrationKind.HELM, txt(R.string.integration_helm_denied), unread = true))
      HelmSeen.NONE, null -> emptyList()
    }

  /** The groups whose kinds an integration found by its group reads, beyond that group. */
  private val alsoReads = mapOf(IntegrationKind.FLUX to listOf(IntegrationPages.FLUX_HELM), IntegrationKind.KARPENTER to listOf(Karpenter.AWS, Karpenter.AZURE))

  /**
   * Cluster Autoscaler, by the status it publishes ([statuses], the namespaces that hold
   * `cluster-autoscaler-status`), else by a Service of its chart (named or labelled
   * cluster-autoscaler) where it publishes none. The namespace of its status is what its page
   * opens; one known by its Service alone has no page.
   */
  fun fromAutoscaler(statuses: List<String>?, services: List<ServiceInfo>): List<Integration> {
    statuses?.firstOrNull()?.let { ns -> return listOf(Integration(IntegrationKind.CLUSTER_AUTOSCALER, raw("$ns/${ClusterAutoscaler.STATUS}"), namespace = ns)) }
    val service = services.firstOrNull { s -> "cluster-autoscaler" in s.name || s.labels[APP].orEmpty().contains("cluster-autoscaler") } ?: return emptyList()
    return listOf(Integration(IntegrationKind.CLUSTER_AUTOSCALER, txt(R.string.integration_autoscaler_no_status, "${service.namespace}/${service.name}")))
  }

  /**
   * Integrations told by the API groups the cluster serves. One whose groups serve none of its
   * kinds at a version Lookout knows ([KnownVersions], by the [versions] each group serves) is
   * listed as unread, with what the cluster serves: it adds nothing to the app.
   */
  fun fromGroups(served: Set<String>, versions: Map<String, List<String>>? = null): List<Integration> =
    groups.filter { it.first in served }.map { (group, kind) ->
      if (versions == null || KnownVersions.servesAny(listOf(group) + alsoReads[kind].orEmpty().filter { it in served }, versions)) Integration(kind, raw(group))
      else Integration(kind, txt(R.string.integration_version_unknown, group, versions[group].orEmpty().joinToString()), unread = true)
    }

  /**
   * Integrations reached over HTTP, told apart by service names: the defaults of the
   * VictoriaMetrics operator, kube-prometheus-stack and the plain charts. Mimir and the log
   * stores are told by their chart's labels as well, and the Service that answers queries is
   * picked among theirs.
   */
  fun fromServices(services: List<ServiceInfo>): List<Integration> {
    val found = mutableListOf<Integration>()
    val ranked = mutableListOf<Pair<Int, Integration>>()
    for (s in services) {
      val store = mimir(s) ?: victoriaLogs(s) ?: loki(s)
      if (store != null) {
        ranked += store
        continue
      }
      val n = s.name
      fun port(p: Int) = if (p in s.ports) p else null
      when {
        n.startsWith("vmselect-") -> port(8481)?.let { found += Integration(IntegrationKind.VICTORIA_METRICS, txt(R.string.integration_cluster), ServiceRef(s.namespace, n, it), "/select/0/prometheus") }
        n.startsWith("vmsingle-") -> port(8429)?.let { found += Integration(IntegrationKind.VICTORIA_METRICS, txt(R.string.integration_single_node), ServiceRef(s.namespace, n, it)) }
        n == "prometheus-operated" || (n.contains("prometheus") && !n.contains("node-exporter") && !n.contains("operator") && 9090 in s.ports) ->
          port(9090)?.let { found += Integration(IntegrationKind.PROMETHEUS, raw(""), ServiceRef(s.namespace, n, it)) }
        n.startsWith("vmalertmanager-") || n == "alertmanager-operated" || (n.contains("alertmanager") && 9093 in s.ports) ->
          port(9093)?.let { found += Integration(IntegrationKind.ALERTMANAGER, raw(""), ServiceRef(s.namespace, n, it)) }
        n.startsWith("vmalert-") -> port(8080)?.let { found += Integration(IntegrationKind.VMALERT, raw(""), ServiceRef(s.namespace, n, it)) }
      }
    }
    // Mimir or a log store has several Services in a namespace: the one closest to its readers is asked.
    found += ranked.groupBy { it.second.kind to it.second.service?.namespace }.values.map { same -> same.minBy { it.first }.second }
    // Operators often publish the same backend twice (a headless "-operated" and a named one).
    return found.distinctBy { it.kind to it.service?.namespace }.sortedBy { it.kind.ordinal }
  }

  private const val APP = "app.kubernetes.io/name"
  private const val COMPONENT = "app.kubernetes.io/component"

  /** The Services of a Mimir that take writes, store, keep the ring or serve its own parts, and answer no query from outside. */
  private val MIMIR_NOT =
    listOf(
      "headless", "gossip-ring", "memberlist", "distributor", "ingester", "store-gateway", "compactor", "alertmanager", "ruler", "querier", "query-scheduler",
      "overrides-exporter", "cache", "memcached", "rollout-operator", "minio", "kafka", "admin-api", "continuous-test", "smoke-test",
    )

  /**
   * The Services of a Mimir that answer queries, the one closest to its readers first, with the
   * ports each listens on. The gateway of the mimir-distributed chart (nginx in its older
   * versions) listens on 80 and routes rule reads to the ruler; the query frontend listens on
   * the server's 8080 and answers queries only.
   */
  private val MIMIR_READ = listOf("gateway" to listOf(80, 8080), "nginx" to listOf(80, 8080), "query-frontend" to listOf(8080))

  /**
   * The ports of a Mimir single binary: the server's default, then the one Mimir's own examples
   * and tutorials listen on.
   */
  private val MIMIR_SINGLE = listOf(8080, 9009)

  /**
   * Mimir, by its name or its chart's label: the gateway when there is one, else the query
   * frontend of a distributed install, else the single binary on one of [MIMIR_SINGLE]. All
   * answer the Prometheus API under [Mimir.PATH_PREFIX].
   */
  private fun mimir(s: ServiceInfo): Pair<Int, Integration>? {
    val component = s.labels[COMPONENT].orEmpty()
    if ("mimir" !in s.name && s.labels[APP] != "mimir") return null
    if (MIMIR_NOT.any { it in s.name || it in component }) return null
    MIMIR_READ.forEachIndexed { rank, (part, ports) ->
      if (part in s.name || part == component) return ports.firstOrNull { it in s.ports }?.let { rank to Integration(IntegrationKind.MIMIR, raw(part), ServiceRef(s.namespace, s.name, it), Mimir.PATH_PREFIX) }
    }
    return MIMIR_SINGLE.firstOrNull { it in s.ports }?.let { MIMIR_READ.size to Integration(IntegrationKind.MIMIR, txt(R.string.integration_single_binary), ServiceRef(s.namespace, s.name, it), Mimir.PATH_PREFIX) }
  }

  /** The parts of VictoriaLogs that store or collect, and answer no query. */
  private val VL_NOT = listOf("vlinsert", "vlstorage", "vlagent", "collector", "vector")

  /**
   * VictoriaLogs, by the names of its operator (`vlsingle-`, `vlselect-`) and of its charts
   * (`victoria-logs-single`, `victoria-logs-cluster`): a single node answers on 9428, the
   * vlselect of a cluster on 9471, both under the same paths.
   */
  private fun victoriaLogs(s: ServiceInfo): Pair<Int, Integration>? {
    val app = s.labels[APP].orEmpty()
    val named = s.name.startsWith("vlsingle-") || s.name.startsWith("vlselect-") || "victoria-logs" in s.name || app in setOf("vlsingle", "vlselect") || app.startsWith("victoria-logs")
    if (!named || VL_NOT.any { it in s.name || it in app }) return null
    val select = "vlselect" in s.name || app == "vlselect"
    return when {
      select && 9471 in s.ports -> 0 to Integration(IntegrationKind.VICTORIA_LOGS, txt(R.string.integration_cluster), ServiceRef(s.namespace, s.name, 9471))
      !select && 9428 in s.ports -> 1 to Integration(IntegrationKind.VICTORIA_LOGS, txt(R.string.integration_single_node), ServiceRef(s.namespace, s.name, 9428))
      else -> null
    }
  }

  /** The Services of a Loki that take writes, keep the ring or serve its own parts, and answer no query. */
  private val LOKI_NOT =
    listOf("headless", "memberlist", "canary", "write", "distributor", "ingester", "compactor", "ruler", "index-gateway", "backend", "cache", "memcached", "bloom", "promtail", "alloy", "minio", "operator")

  /** The Services of a Loki that answer queries, the one closest to its readers first, with the ports each listens on. */
  private val LOKI_READ = listOf("gateway" to listOf(80, 8080, 3100), "query-frontend" to listOf(3100), "read" to listOf(3100), "querier" to listOf(3100))

  /**
   * Loki, by its name or its chart's label: the gateway when there is one, else the query
   * frontend, the read path or the querier of a distributed install, else the single binary on
   * 3100.
   */
  private fun loki(s: ServiceInfo): Pair<Int, Integration>? {
    val component = s.labels[COMPONENT].orEmpty()
    if ("loki" !in s.name && s.labels[APP] != "loki") return null
    if (LOKI_NOT.any { it in s.name || it in component }) return null
    LOKI_READ.forEachIndexed { rank, (part, ports) ->
      if (part in s.name || part == component) return ports.firstOrNull { it in s.ports }?.let { rank to Integration(IntegrationKind.LOKI, raw(part), ServiceRef(s.namespace, s.name, it)) }
    }
    return if (3100 in s.ports) LOKI_READ.size to Integration(IntegrationKind.LOKI, txt(R.string.integration_single_binary), ServiceRef(s.namespace, s.name, 3100)) else null
  }
}
