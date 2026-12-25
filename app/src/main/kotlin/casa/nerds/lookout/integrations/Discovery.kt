package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KnownVersions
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
  ARGO_ROLLOUTS("Argo Rollouts"),
  FLUX("Flux"),
  HELM("Helm"),
  ROOK_CEPH("Rook Ceph"),
  LONGHORN("Longhorn"),
  CROSSPLANE("Crossplane"),
  CERT_MANAGER("cert-manager"),
  EXTERNAL_SECRETS("External Secrets"),
  SEALED_SECRETS("Sealed Secrets"),
  POLICY_REPORTS("Policy reports"),
  CLOUDNATIVE_PG("CloudNativePG"),
  GATEWAY_API("Gateway API"),
  ENVOY_GATEWAY("Envoy Gateway"),
  TRAEFIK("Traefik"),
  CILIUM_LB_IPAM("Cilium LB IPAM"),
  METALLB("MetalLB"),
  KUEUE("Kueue"),
  VELERO("Velero"),
  KOPIUR("Kopiur"),
  KARPENTER("Karpenter"),
  CLUSTER_AUTOSCALER("Cluster Autoscaler"),
  VERTICAL_POD_AUTOSCALER("Vertical Pod Autoscaler"),
  KEDA("KEDA"),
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
 * [headers] go with every request to it (the tenant of a Mimir or a Loki). [unread] says Lookout cannot
 * use it: the credentials cannot read what would tell whether it is there, or the cluster serves
 * its kinds only at versions Lookout does not know. It adds nothing to the app, and [detail] says why.
 * [operated] says that an object of an operator ([Operated]) runs it. [within] is the cluster to
 * ask for of a metrics store that holds several ([SharedStore]). [given] is what a person named, null
 * for what discovery found. [clusters] tells the alerts of the clusters that share an Alertmanager apart.
 */
data class Integration(
  val kind: IntegrationKind,
  val detail: Txt,
  val service: ServiceRef? = null,
  val pathPrefix: String = "",
  val headers: Map<String, String> = emptyMap(),
  val unread: Boolean = false,
  val namespace: String? = null,
  val operated: Boolean = false,
  val within: StoreCluster? = null,
  val given: GivenService? = null,
  val clusters: AlertClusters? = null,
) {
  val id: String
    get() = kind.name + (service?.let { "@" + it.toString() } ?: "")
}

@Serializable
data class ServiceRef(val namespace: String, val name: String, val port: Int, val https: Boolean = false) {
  override fun toString() = "$namespace/$name:$port"

  /** The API server proxy path to this service, asked over TLS when it is [https], with an optional path behind it. */
  fun proxyPath(path: String = "") = "/api/v1/namespaces/$namespace/services/${if (https) "https:" else ""}$name:$port/proxy$path"

  /** [proxyPath] to one [pod] behind this service, on the port [at] it listens on. */
  fun podPath(pod: String, at: Int, path: String = "") = "/api/v1/namespaces/$namespace/pods/${if (https) "https:" else ""}$pod:$at/proxy$path"
}

/**
 * A Service as discovery keeps it; [labels] are its `app.kubernetes.io/` ones, which name what a
 * chart installed. [selector] is kept for the Services of a monitoring stack only, where it tells
 * two Services of one backend from two backends; null when not kept.
 */
@Serializable data class ServiceInfo(val namespace: String, val name: String, val ports: List<Int>, val labels: Map<String, String> = emptyMap(), val selector: Map<String, String>? = null)

object Discovery {

  /** Integrations told apart by the API groups the cluster serves. */
  private val groups =
    listOf(
      Argo.GROUP to IntegrationKind.ARGO_CD,
      Argo.GROUP to IntegrationKind.ARGO_ROLLOUTS,
      "kustomize.toolkit.fluxcd.io" to IntegrationKind.FLUX,
      "ceph.rook.io" to IntegrationKind.ROOK_CEPH,
      Longhorn.GROUP to IntegrationKind.LONGHORN,
      CrossplanePages.API to IntegrationKind.CROSSPLANE,
      "cert-manager.io" to IntegrationKind.CERT_MANAGER,
      ExternalSecretsPages.GROUP to IntegrationKind.EXTERNAL_SECRETS,
      SealedSecrets.GROUP to IntegrationKind.SEALED_SECRETS,
      PolicyReports.POLICY to IntegrationKind.POLICY_REPORTS,
      PolicyReports.OPEN to IntegrationKind.POLICY_REPORTS,
      "postgresql.cnpg.io" to IntegrationKind.CLOUDNATIVE_PG,
      "gateway.networking.k8s.io" to IntegrationKind.GATEWAY_API,
      EnvoyPolicies.GROUP to IntegrationKind.ENVOY_GATEWAY,
      TraefikPages.GROUP to IntegrationKind.TRAEFIK,
      AddressPools.CILIUM to IntegrationKind.CILIUM_LB_IPAM,
      AddressPools.METALLB to IntegrationKind.METALLB,
      Kueue.GROUP to IntegrationKind.KUEUE,
      VeleroPages.GROUP to IntegrationKind.VELERO,
      KopiurPages.GROUP to IntegrationKind.KOPIUR,
      Karpenter.GROUP to IntegrationKind.KARPENTER,
      Keda.GROUP to IntegrationKind.KEDA,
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
  private val alsoReads = mapOf(IntegrationKind.FLUX to listOf(FluxPages.HELM), IntegrationKind.KARPENTER to listOf(Karpenter.AWS, Karpenter.AZURE))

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
   * listed as unread, with what the cluster serves: it adds nothing to the app. The projects of
   * Argo share one group: [argoApps] says whether it serves the Application of Argo CD, and
   * [argoRollouts] the Rollout of Argo Rollouts, null when that was not read. The group is then
   * taken as Argo CD's. One that has two groups is told once, by the one Lookout can read.
   */
  fun fromGroups(served: Set<String>, versions: Map<String, List<String>>? = null, argoApps: Boolean? = null, argoRollouts: Boolean? = null): List<Integration> =
    groups
      .filter { (group, kind) -> group in served && (kind != IntegrationKind.ARGO_CD || argoApps != false) && (kind != IntegrationKind.ARGO_ROLLOUTS || argoRollouts == true) }
      .map { (group, kind) ->
        if (versions == null || KnownVersions.servesAny(listOf(group) + alsoReads[kind].orEmpty().filter { it in served }, versions)) Integration(kind, raw(group))
        else Integration(kind, txt(R.string.integration_version_unknown, group, versions[group].orEmpty().joinToString()), unread = true)
      }
      .groupBy { it.kind }
      .values
      .map { same -> same.firstOrNull { !it.unread } ?: same.first() }

  /** [service] with what discovery tells an integration by. */
  fun kept(service: ServiceItem): ServiceInfo {
    val name = service.metadata.name
    val labels = service.metadata.labels.filterKeys { it.startsWith("app.kubernetes.io/") }
    val selector = service.spec.selector?.takeIf { it.isNotEmpty() && STACK.any { part -> part in name || part in labels[APP].orEmpty() } }
    return ServiceInfo(service.metadata.namespace, name, service.spec.ports.map { it.port }, labels, selector)
  }

  /** What the Services of a monitoring stack have in their name or their chart's. */
  private val STACK = listOf("prometheus", "alertmanager", "vmselect", "vmsingle", "vmalert", "victoria-metrics")

  /**
   * Integrations reached over HTTP, told apart by service names and by the labels of their
   * charts: the VictoriaMetrics operator, kube-prometheus-stack and the plain charts of both,
   * Mimir and the log stores, whose Service that answers queries is picked among theirs. What an
   * operator runs ([operated]) is asked under the prefix and the scheme its object gives.
   */
  fun fromServices(services: List<ServiceInfo>, operated: List<Operated> = emptyList()): List<Integration> {
    val found = mutableListOf<Pair<ServiceInfo, Integration>>()
    val ranked = mutableListOf<Pair<Int, Integration>>()
    for (s in services) {
      val store = mimir(s) ?: victoriaLogs(s) ?: loki(s)
      if (store != null) {
        ranked += store
        continue
      }
      monitoring(s)?.let { found += s to it }
    }
    // Mimir or a log store has several Services in a namespace: the one closest to its readers is asked.
    val stores = ranked.groupBy { it.second.kind to it.second.service?.namespace }.values.map { same -> same.minBy { it.first }.second }
    val stack = found.groupBy { (s, i) -> i.kind to s.namespace }.values.flatMap { same -> perBackend(same, operated) }
    return (stack + stores).sortedBy { it.kind.ordinal }
  }

  /**
   * One integration per backend among [same], the Services of one kind in one namespace.
   * Operators and charts publish a backend several times (a headless "-operated" Service and a
   * named one): Services of one operator's object, or with one selector, are the same. A Service
   * nothing tells the backend of counts for no other.
   */
  private fun perBackend(same: List<Pair<ServiceInfo, Integration>>, operated: List<Operated>): List<Integration> {
    val here = operated.filter { o -> same.first().let { (s, i) -> o.kind == i.kind && o.namespace == s.namespace } }
    val backends =
      same.map { (s, i) ->
        val owner = s.selector?.let { selector -> here.firstOrNull { it.behind(selector) } } ?: here.singleOrNull()?.takeIf { s.name.endsWith(OPERATED) }
        val asked = if (owner == null) i else i.copy(service = i.service?.copy(https = owner.https), pathPrefix = owner.prefix + i.pathPrefix, operated = true)
        // The "-operated" Service picks the pods of every object of its operator in the namespace.
        val backend: Any? = owner?.name ?: s.selector?.takeIf { !s.name.endsWith(OPERATED) }
        backend to asked
      }
    val told = backends.filter { it.first != null }.distinctBy { it.first }
    return (if (told.size > 1) told else backends.take(1)).map { it.second }
  }

  private const val OPERATED = "-operated"

  /**
   * A metrics store, an Alertmanager or a vmalert, by the names its operator or its chart gives
   * its Service, or by its chart's label. VictoriaMetrics listens on 8428 and vmalert on 8880
   * where their charts install them, on 8429 and 8080 where the operator does.
   */
  private fun monitoring(s: ServiceInfo): Integration? {
    val n = s.name
    val app = s.labels[APP].orEmpty()
    val component = s.labels[COMPONENT].orEmpty()
    fun chart(name: String) = app == name || name in n
    fun on(kind: IntegrationKind, detail: Txt, vararg ports: Int, prefix: String = "") = ports.firstOrNull { it in s.ports }?.let { Integration(kind, detail, ServiceRef(s.namespace, n, it), prefix) }
    return when {
      n.startsWith("vmselect-") || (chart("victoria-metrics-cluster") && ("vmselect" in n || component == "vmselect")) ->
        on(IntegrationKind.VICTORIA_METRICS, txt(R.string.integration_cluster), 8481, prefix = "/select/0/prometheus")
      n.startsWith("vmsingle-") || chart("victoria-metrics-single") -> on(IntegrationKind.VICTORIA_METRICS, txt(R.string.integration_single_node), 8429, 8428)
      // The community chart publishes its server on 80.
      n.endsWith("prometheus-server") || (app == "prometheus" && component == "server") -> on(IntegrationKind.PROMETHEUS, raw(""), 9090, 80)
      n.contains("prometheus") && !n.contains("node-exporter") && !n.contains("operator") && 9090 in s.ports -> on(IntegrationKind.PROMETHEUS, raw(""), 9090)
      n.contains("alertmanager") -> on(IntegrationKind.ALERTMANAGER, raw(""), 9093)
      n.startsWith("vmalert-") || chart("victoria-metrics-alert") -> on(IntegrationKind.VMALERT, raw(""), 8080, 8880)
      else -> null
    }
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
