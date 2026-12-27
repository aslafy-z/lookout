package casa.nerds.lookout.integrations

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoveryTest {

  @Test
  fun findsTheLabStack() {
    val services =
      listOf(
        ServiceInfo("monitoring", "vmselect-vm-stack-victoria-metrics-k8s-stack", listOf(8481)),
        ServiceInfo("monitoring", "vminsert-vm-stack-victoria-metrics-k8s-stack", listOf(8480)),
        ServiceInfo("monitoring", "vmalert-vm-stack-victoria-metrics-k8s-stack", listOf(8080)),
        ServiceInfo("monitoring", "vmalertmanager-vm-stack-victoria-metrics-k8s-stack", listOf(9093, 9094)),
        ServiceInfo("monitoring", "vm-stack-prometheus-node-exporter", listOf(9100)),
        ServiceInfo("argo-system", "argocd-server", listOf(80, 443)),
      )
    val found = Discovery.fromServices(services)
    assertEquals(listOf(IntegrationKind.VICTORIA_METRICS, IntegrationKind.ALERTMANAGER, IntegrationKind.VMALERT), found.map { it.kind })
    assertEquals("/select/0/prometheus", found.first().pathPrefix)
    assertEquals(
      "/api/v1/namespaces/monitoring/services/vmselect-vm-stack-victoria-metrics-k8s-stack:8481/proxy/select/0/prometheus/api/v1/query",
      found.first().service!!.proxyPath(found.first().pathPrefix + "/api/v1/query"),
    )
  }

  @Test
  fun keepsOnePrometheusAndOneAlertmanagerPerNamespace() {
    val services =
      listOf(
        ServiceInfo("monitoring", "prometheus-operated", listOf(9090)),
        ServiceInfo("monitoring", "kube-prometheus-stack-prometheus", listOf(9090, 8080)),
        ServiceInfo("monitoring", "alertmanager-operated", listOf(9093)),
        ServiceInfo("monitoring", "kube-prometheus-stack-alertmanager", listOf(9093)),
        ServiceInfo("monitoring", "kube-prometheus-stack-operator", listOf(443)),
      )
    assertEquals(listOf(IntegrationKind.PROMETHEUS, IntegrationKind.ALERTMANAGER), Discovery.fromServices(services).map { it.kind })
  }

  private fun chart(name: String, component: String? = null) = listOfNotNull("app.kubernetes.io/name" to name, component?.let { "app.kubernetes.io/component" to it }).toMap()

  @Test
  fun findsTheCommunityPrometheusChart() {
    val services =
      listOf(
        ServiceInfo("monitoring", "prometheus-alertmanager", listOf(9093), chart("alertmanager")),
        ServiceInfo("monitoring", "prometheus-kube-state-metrics", listOf(8080), chart("kube-state-metrics", "metrics")),
        ServiceInfo("monitoring", "prometheus-prometheus-node-exporter", listOf(9100), chart("prometheus-node-exporter", "metrics")),
        ServiceInfo("monitoring", "prometheus-prometheus-pushgateway", listOf(9091), chart("prometheus-pushgateway")),
        ServiceInfo("monitoring", "prometheus-server", listOf(80), chart("prometheus", "server")),
      )
    assertEquals(listOf("PROMETHEUS@monitoring/prometheus-server:80", "ALERTMANAGER@monitoring/prometheus-alertmanager:9093"), Discovery.fromServices(services).map { it.id })
    // Named by hand, its labels still tell it.
    assertEquals("PROMETHEUS@m/metrics:80", Discovery.fromServices(listOf(ServiceInfo("m", "metrics", listOf(80), chart("prometheus", "server")))).single().id)
  }

  @Test
  fun findsTheVictoriaMetricsChartsWithoutTheOperator() {
    fun found(vararg services: ServiceInfo) = Discovery.fromServices(services.toList())
    val single = found(ServiceInfo("m", "vm-victoria-metrics-single-server", listOf(8428), chart("victoria-metrics-single"))).single()
    assertEquals("VICTORIA_METRICS@m/vm-victoria-metrics-single-server:8428", single.id)
    assertEquals("", single.pathPrefix)
    assertEquals("the name its operator gives, on the chart's port", "VICTORIA_METRICS@m/vmsingle-vm:8428", found(ServiceInfo("m", "vmsingle-vm", listOf(8428), chart("vmsingle"))).single().id)
    val cluster =
      found(
          ServiceInfo("m", "vm-victoria-metrics-cluster-vminsert", listOf(8480), chart("victoria-metrics-cluster")),
          ServiceInfo("m", "vm-victoria-metrics-cluster-vmselect", listOf(8481), chart("victoria-metrics-cluster")),
          ServiceInfo("m", "vm-victoria-metrics-cluster-vmstorage", listOf(8482, 8401, 8400), chart("victoria-metrics-cluster")),
        )
        .single()
    assertEquals("VICTORIA_METRICS@m/vm-victoria-metrics-cluster-vmselect:8481", cluster.id)
    assertEquals("/select/0/prometheus", cluster.pathPrefix)
    val alert =
      found(
        ServiceInfo("m", "vm-victoria-metrics-alert-alertmanager", listOf(9093), chart("victoria-metrics-alert")),
        ServiceInfo("m", "vm-victoria-metrics-alert-server", listOf(8880), chart("victoria-metrics-alert")),
      )
    assertEquals(listOf("ALERTMANAGER@m/vm-victoria-metrics-alert-alertmanager:9093", "VMALERT@m/vm-victoria-metrics-alert-server:8880"), alert.map { it.id })
    assertEquals("an agent stores nothing", emptyList<Integration>(), found(ServiceInfo("m", "vm-victoria-metrics-agent", listOf(8429), chart("victoria-metrics-agent"))))
  }

  /** The Services of the Prometheus operator: one for every Prometheus of the namespace, and the named ones of a chart. */
  private val operatorServices =
    listOf(
      ServiceInfo("monitoring", "prometheus-a", listOf(9090), selector = mapOf("operator.prometheus.io/name" to "a")),
      ServiceInfo("monitoring", "prometheus-b", listOf(9090), selector = mapOf("operator.prometheus.io/name" to "b")),
      ServiceInfo("monitoring", "prometheus-operated", listOf(9090), selector = mapOf("app.kubernetes.io/name" to "prometheus")),
    )

  @Test
  fun twoPrometheusOfOneNamespaceAreBothListed() {
    val run = listOf(Operated(IntegrationKind.PROMETHEUS, "monitoring", "a"), Operated(IntegrationKind.PROMETHEUS, "monitoring", "b", "/prom", https = true))
    val found = Discovery.fromServices(operatorServices, run)
    assertEquals(listOf("PROMETHEUS@monitoring/prometheus-a:9090", "PROMETHEUS@monitoring/prometheus-b:9090"), found.map { it.id })
    assertEquals(listOf(true, true), found.map { it.operated })
    // Each is asked as its own object says.
    assertEquals("/api/v1/namespaces/monitoring/services/https:prometheus-b:9090/proxy/prom", found[1].service!!.proxyPath(found[1].pathPrefix))
    assertEquals("", found[0].pathPrefix)
    // Their selectors tell them apart where the objects cannot be read.
    assertEquals(found.map { it.id }, Discovery.fromServices(operatorServices).map { it.id })
  }

  @Test
  fun onePrometheusPublishedTwiceIsListedOnce() {
    val run = listOf(Operated(IntegrationKind.PROMETHEUS, "monitoring", "a", "/prom"))
    val found = Discovery.fromServices(operatorServices.filterNot { it.name == "prometheus-b" }, run).single()
    assertEquals("PROMETHEUS@monitoring/prometheus-a:9090", found.id)
    assertEquals("/prom", found.pathPrefix)
    val alone = Discovery.fromServices(operatorServices.takeLast(1), run).single()
    assertEquals("prometheus-operated is asked under the prefix of the one it stands for", "/prom", alone.pathPrefix)
    // A Prometheus installed by hand next to the operator's is another one.
    val both = Discovery.fromServices(operatorServices.takeLast(1) + ServiceInfo("monitoring", "prometheus-server", listOf(80), chart("prometheus", "server"), mapOf("app.kubernetes.io/component" to "server")), run)
    assertEquals(listOf("prometheus-operated" to true, "prometheus-server" to false), both.map { it.service!!.name to it.operated })
    assertEquals("", both[1].pathPrefix)
  }

  @Test
  fun aServiceKeepsItsSelectorOnlyInAMonitoringStack() {
    fun kept(name: String) = Discovery.kept(ServiceItem(ServiceMeta(name, "ns", mapOf("app.kubernetes.io/name" to "x", "team" to "a")), ServiceSpec(listOf(ServicePort(9090)), mapOf("app" to name))))
    assertEquals(ServiceInfo("ns", "web", listOf(9090), mapOf("app.kubernetes.io/name" to "x")), kept("web"))
    assertEquals(mapOf("app" to "prometheus-a"), kept("prometheus-a").selector)
  }

  @Test
  fun aGroupOfArgoWithoutApplicationsIsNoArgoCd() {
    assertEquals(emptyList<Integration>(), Discovery.fromGroups(setOf("argoproj.io"), mapOf("argoproj.io" to listOf("v1alpha1")), argoApps = false))
    for (known in listOf(true, null)) assertEquals(IntegrationKind.ARGO_CD, Discovery.fromGroups(setOf("argoproj.io"), mapOf("argoproj.io" to listOf("v1alpha1")), argoApps = known).single().kind)
  }

  /** Where the kinds of the group are not known, it is taken as Argo CD's alone. */
  @Test
  fun argoRolloutsIsFoundWhereItsKindIsServed() {
    fun found(apps: Boolean?, rollouts: Boolean?) = Discovery.fromGroups(setOf("argoproj.io"), mapOf("argoproj.io" to listOf("v1alpha1")), apps, rollouts).map { it.kind }
    assertEquals(listOf(IntegrationKind.ARGO_CD, IntegrationKind.ARGO_ROLLOUTS), found(apps = true, rollouts = true))
    assertEquals(listOf(IntegrationKind.ARGO_ROLLOUTS), found(apps = false, rollouts = true))
    assertEquals(emptyList<IntegrationKind>(), found(apps = false, rollouts = false))
    assertEquals(listOf(IntegrationKind.ARGO_CD), found(apps = null, rollouts = null))
  }

  @Test
  fun findsOperatorsByApiGroup() {
    val found = Discovery.fromGroups(setOf("argoproj.io", "ceph.rook.io", "apps", "cert-manager.io", "external-secrets.io", "traefik.io", "autoscaling", "autoscaling.k8s.io"))
    assertEquals(listOf(IntegrationKind.ARGO_CD, IntegrationKind.ROOK_CEPH, IntegrationKind.CERT_MANAGER, IntegrationKind.EXTERNAL_SECRETS, IntegrationKind.TRAEFIK, IntegrationKind.VERTICAL_POD_AUTOSCALER), found.map { it.kind })
  }

  @Test
  fun anOperatorServedAtUnknownVersionsOnlyIsFoundButUnread() {
    val versions = mapOf("argoproj.io" to listOf("v1"), "ceph.rook.io" to listOf("v1"), "kustomize.toolkit.fluxcd.io" to listOf("v2"), "helm.toolkit.fluxcd.io" to listOf("v2"))
    val found = Discovery.fromGroups(setOf("argoproj.io", "ceph.rook.io", "kustomize.toolkit.fluxcd.io", "helm.toolkit.fluxcd.io"), versions)
    val argo = found.single { it.kind == IntegrationKind.ARGO_CD }
    assertEquals(true, argo.unread)
    assertEquals("argoproj.io serves v1, a version Lookout does not know yet", argo.detail.en())
    assertEquals(false, found.single { it.kind == IntegrationKind.ROOK_CEPH }.unread)
    // Flux is usable while one of its kinds is: its HelmReleases here.
    assertEquals(false, found.single { it.kind == IntegrationKind.FLUX }.unread)
  }

  @Test
  fun findsTalosFromTheNodesOsImage() {
    val talos = Discovery.fromNodes(listOf("Talos (v1.14.7)", "Talos (v1.14.7)", "Ubuntu 24.04 LTS")).single()
    assertEquals(IntegrationKind.TALOS, talos.kind)
    assertEquals("Kubernetes reports Talos v1.14.7 on 2 of 3 nodes.", talos.detail.en())
    assertEquals(emptyList<Integration>(), Discovery.fromNodes(listOf("Ubuntu 24.04 LTS")))
  }

  @Test
  fun findsVictoriaLogsByOperatorAndChartNames() {
    fun found(vararg services: ServiceInfo) = Discovery.fromServices(services.toList()).filter { it.kind == IntegrationKind.VICTORIA_LOGS }
    assertEquals("logging/vlsingle-lookout:9428", found(ServiceInfo("logging", "vlsingle-lookout", listOf(9428))).single().service.toString())
    assertEquals("logs/vl-victoria-logs-single-server:9428", found(ServiceInfo("logs", "vl-victoria-logs-single-server", listOf(9428))).single().service.toString())
    // A cluster is asked at its vlselect, never where it takes or keeps the lines, nor at its collector.
    val cluster =
      found(
        ServiceInfo("logs", "vlinsert-main", listOf(9481)),
        ServiceInfo("logs", "vlselect-main", listOf(9471)),
        ServiceInfo("logs", "vlstorage-main", listOf(9491)),
        ServiceInfo("logs", "vl-victoria-logs-collector", listOf(9429)),
      )
    assertEquals(listOf("logs/vlselect-main:9471"), cluster.map { it.service.toString() })
    // A name of one's own, told by the chart's label.
    assertEquals("obs/logs:9428", found(ServiceInfo("obs", "logs", listOf(9428), mapOf("app.kubernetes.io/name" to "victoria-logs-single"))).single().service.toString())
  }

  @Test
  fun asksLokiWhereItAnswersQueries() {
    fun found(vararg services: ServiceInfo) = Discovery.fromServices(services.toList()).filter { it.kind == IntegrationKind.LOKI }.map { it.service.toString() }
    // The single binary of the chart, with the Services next to it.
    assertEquals(
      listOf("logging/loki:3100"),
      found(ServiceInfo("logging", "loki", listOf(3100, 9095)), ServiceInfo("logging", "loki-headless", listOf(3100)), ServiceInfo("logging", "loki-memberlist", listOf(7946)), ServiceInfo("logging", "loki-canary", listOf(3500))),
    )
    // The gateway comes before the read path, and the write path is never asked.
    assertEquals(
      listOf("logging/loki-gateway:80"),
      found(ServiceInfo("logging", "loki-backend", listOf(3100)), ServiceInfo("logging", "loki-gateway", listOf(80)), ServiceInfo("logging", "loki-read", listOf(3100)), ServiceInfo("logging", "loki-write", listOf(3100))),
    )
    assertEquals(
      listOf("logging/loki-query-frontend:3100"),
      found(
        ServiceInfo("logging", "loki-distributor", listOf(3100)),
        ServiceInfo("logging", "loki-index-gateway", listOf(3100)),
        ServiceInfo("logging", "loki-ingester", listOf(3100)),
        ServiceInfo("logging", "loki-querier", listOf(3100)),
        ServiceInfo("logging", "loki-query-frontend", listOf(3100)),
        ServiceInfo("logging", "loki-query-frontend-headless", listOf(3100)),
      ),
    )
    assertEquals(listOf("obs/logs:3100"), found(ServiceInfo("obs", "logs", listOf(3100), mapOf("app.kubernetes.io/name" to "loki", "app.kubernetes.io/component" to "single-binary"))))
    assertEquals(emptyList<String>(), found(ServiceInfo("logging", "promtail-metrics", listOf(3101)), ServiceInfo("logging", "loki-promtail", listOf(3101))))
  }

  @Test
  fun logStoresSitWithTheOtherIntegrationsAndCanBeTurnedOff() {
    val found = Discovery.fromServices(listOf(ServiceInfo("logging", "loki", listOf(3100)), ServiceInfo("logging", "vlsingle-lookout", listOf(9428)), ServiceInfo("monitoring", "vmsingle-lookout", listOf(8429))))
    assertEquals(listOf(IntegrationKind.VICTORIA_METRICS, IntegrationKind.VICTORIA_LOGS, IntegrationKind.LOKI), found.map { it.kind })
    assertEquals(true, found.all { it.kind.switchable })
  }

  @Test
  fun helmIsFoundWhereItStoresAReleaseAndCanBeTurnedOff() {
    val found = Discovery.fromHelm(HelmSeen.FOUND).single()
    assertEquals(IntegrationKind.HELM, found.kind)
    assertEquals("owner=helm", found.detail.en())
    assertEquals(false, found.unread)
    assertEquals(true, found.kind.switchable)
    assertEquals(emptyList<Integration>(), Discovery.fromHelm(HelmSeen.NONE))
    assertEquals(emptyList<Integration>(), Discovery.fromHelm(null))
  }

  @Test
  fun helmSaysWhatIsMissingWhereSecretsCannotBeListed() {
    val unread = Discovery.fromHelm(HelmSeen.DENIED).single()
    assertEquals(true, unread.unread)
    assertEquals("may not list Secrets", unread.detail.en())
  }

  @Test
  fun karpenterIsFoundByItsGroupAndReadAtV1() {
    assertEquals(listOf(IntegrationKind.KARPENTER), Discovery.fromGroups(setOf("karpenter.sh", "karpenter.k8s.aws")).map { it.kind })
    val old = Discovery.fromGroups(setOf("karpenter.sh"), mapOf("karpenter.sh" to listOf("v1beta1"))).single()
    assertEquals(true, old.unread)
    assertEquals(false, Discovery.fromGroups(setOf("karpenter.sh"), mapOf("karpenter.sh" to listOf("v1", "v1beta1"))).single().unread)
    assertEquals(false, IntegrationKind.KARPENTER.switchable)
  }

  @Test
  fun clusterAutoscalerIsFoundByItsStatusElseByItsService() {
    val byStatus = Discovery.fromAutoscaler(listOf("kube-system"), emptyList()).single()
    assertEquals(IntegrationKind.CLUSTER_AUTOSCALER, byStatus.kind)
    assertEquals("kube-system", byStatus.namespace)
    assertEquals("kube-system/cluster-autoscaler-status", byStatus.detail.en())
    val chart = ServiceInfo("autoscaler", "lab-aws-cluster-autoscaler", listOf(8085), mapOf("app.kubernetes.io/name" to "aws-cluster-autoscaler"))
    val byService = Discovery.fromAutoscaler(emptyList(), listOf(ServiceInfo("default", "kubernetes", listOf(443)), chart)).single()
    assertEquals(null, byService.namespace)
    assertEquals("autoscaler/lab-aws-cluster-autoscaler, no status published", byService.detail.en())
    assertEquals(emptyList<Integration>(), Discovery.fromAutoscaler(null, listOf(ServiceInfo("default", "kubernetes", listOf(443)))))
  }
}
