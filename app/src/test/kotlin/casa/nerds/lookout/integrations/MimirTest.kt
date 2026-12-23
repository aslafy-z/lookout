package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Duration
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MimirTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun kube() = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient())

  private val chart = mapOf("app.kubernetes.io/name" to "mimir")

  private fun chart(component: String) = chart + ("app.kubernetes.io/component" to component)

  /** The Services of a mimir-distributed release named `metrics`, with the ports its chart gives them. */
  private val distributed =
    listOf(
      ServiceInfo("mimir", "metrics-mimir-alertmanager", listOf(8080, 9095), chart("alertmanager")),
      ServiceInfo("mimir", "metrics-mimir-alertmanager-headless", listOf(8080, 9095, 9094), chart("alertmanager")),
      ServiceInfo("mimir", "metrics-mimir-compactor", listOf(8080, 9095), chart("compactor")),
      ServiceInfo("mimir", "metrics-mimir-distributor", listOf(8080, 9095), chart("distributor")),
      ServiceInfo("mimir", "metrics-mimir-distributor-headless", listOf(8080, 9095), chart("distributor")),
      ServiceInfo("mimir", "metrics-mimir-gossip-ring", listOf(7946), chart("gossip-ring")),
      ServiceInfo("mimir", "metrics-mimir-ingester-headless", listOf(8080, 9095), chart("ingester")),
      ServiceInfo("mimir", "metrics-mimir-ingester-zone-a", listOf(8080, 9095), chart("ingester")),
      ServiceInfo("mimir", "metrics-mimir-overrides-exporter", listOf(8080, 9095), chart("overrides-exporter")),
      ServiceInfo("mimir", "metrics-mimir-querier", listOf(8080, 9095), chart("querier")),
      ServiceInfo("mimir", "metrics-mimir-query-frontend", listOf(8080, 9095), chart("query-frontend")),
      ServiceInfo("mimir", "metrics-mimir-query-frontend-headless", listOf(8080, 9095), chart("query-frontend")),
      ServiceInfo("mimir", "metrics-mimir-query-scheduler", listOf(8080, 9095), chart("query-scheduler")),
      ServiceInfo("mimir", "metrics-mimir-query-scheduler-headless", listOf(8080, 9095), chart("query-scheduler")),
      ServiceInfo("mimir", "metrics-mimir-ruler", listOf(8080), chart("ruler")),
      ServiceInfo("mimir", "metrics-mimir-store-gateway-headless", listOf(8080, 9095), chart("store-gateway")),
      ServiceInfo("mimir", "metrics-mimir-store-gateway-zone-a", listOf(8080, 9095), chart("store-gateway")),
      ServiceInfo("mimir", "metrics-mimir-chunks-cache", listOf(11211), chart("chunks-cache")),
      ServiceInfo("mimir", "metrics-mimir-gateway", listOf(80, 8080), chart("gateway")),
      ServiceInfo("mimir", "metrics-rollout-operator", listOf(443)),
      ServiceInfo("mimir", "metrics-minio", listOf(9000)),
    )

  @Test
  fun prefersTheGatewayOfTheChart() {
    val found = Discovery.fromServices(distributed).single()
    assertEquals(IntegrationKind.MIMIR, found.kind)
    assertEquals(ServiceRef("mimir", "metrics-mimir-gateway", 80), found.service)
    assertEquals("/prometheus", found.pathPrefix)
    assertEquals("/api/v1/namespaces/mimir/services/metrics-mimir-gateway:80/proxy/prometheus/api/v1/query_range", found.service!!.proxyPath(found.pathPrefix + "/api/v1/query_range"))
  }

  @Test
  fun fallsBackToTheQueryFrontend() {
    val found = Discovery.fromServices(distributed.filterNot { it.name.endsWith("-mimir-gateway") }).single()
    assertEquals(ServiceRef("mimir", "metrics-mimir-query-frontend", 8080), found.service)
    assertEquals("query-frontend", found.detail.en())
  }

  @Test
  fun findsNginxOfOlderCharts() {
    val services = listOf(ServiceInfo("mimir", "m-mimir-nginx", listOf(80), chart("nginx")), ServiceInfo("mimir", "m-mimir-query-frontend", listOf(8080, 9095), chart("query-frontend")))
    assertEquals(ServiceRef("mimir", "m-mimir-nginx", 80), Discovery.fromServices(services).single().service)
  }

  @Test
  fun findsTheSingleBinary() {
    val found = Discovery.fromServices(listOf(ServiceInfo("metrics", "mimir", listOf(8080, 9095)))).single()
    assertEquals(ServiceRef("metrics", "mimir", 8080), found.service)
    assertEquals("single binary", found.detail.en())
  }

  @Test
  fun findsTheSingleBinaryOnThePortOfMimirsExamples() {
    // A monolithic Mimir labelled by its name, with the one port its tutorials use.
    val found = Discovery.fromServices(listOf(ServiceInfo("metrics", "store", listOf(9009), mapOf("app.kubernetes.io/name" to "mimir")))).single()
    assertEquals(IntegrationKind.MIMIR, found.kind)
    assertEquals(ServiceRef("metrics", "store", 9009), found.service)
    assertEquals("/prometheus", found.pathPrefix)
    assertEquals("single binary", found.detail.en())
    // The server's default port goes first when both are there.
    assertEquals(ServiceRef("metrics", "mimir", 8080), Discovery.fromServices(listOf(ServiceInfo("metrics", "mimir", listOf(9009, 8080)))).single().service)
  }

  @Test
  fun readsTheChartLabelsWhenNamesDiffer() {
    val services =
      listOf(
        ServiceInfo("obs", "metrics-read", listOf(8080), chart("query-frontend")),
        ServiceInfo("obs", "metrics-edge", listOf(8080), chart("gateway")),
        ServiceInfo("obs", "metrics-blocks", listOf(8080), chart("store-gateway")),
        ServiceInfo("obs", "metrics-write", listOf(8080), chart("distributor")),
      )
    assertEquals(ServiceRef("obs", "metrics-edge", 8080), Discovery.fromServices(services).single().service)
  }

  @Test
  fun leavesItsAlertmanagerAndOtherStoresAlone() {
    val services = distributed + ServiceInfo("monitoring", "vmsingle-lab", listOf(8429)) + ServiceInfo("monitoring", "prometheus-operated", listOf(9090))
    assertEquals(listOf(IntegrationKind.VICTORIA_METRICS, IntegrationKind.MIMIR, IntegrationKind.PROMETHEUS), Discovery.fromServices(services).map { it.kind })
  }

  @Test
  fun asksVictoriaMetricsThenMimirThenPrometheus() {
    val vm = Integration(IntegrationKind.VICTORIA_METRICS, raw(""), ServiceRef("m", "vmsingle-a", 8429))
    val mimir = Integration(IntegrationKind.MIMIR, raw(""), ServiceRef("m", "mimir-gateway", 80), Mimir.PATH_PREFIX)
    val prometheus = Integration(IntegrationKind.PROMETHEUS, raw(""), ServiceRef("m", "prometheus", 9090))
    val found = listOf(prometheus, mimir, vm)
    assertEquals(vm, MetricsStores.pick(found, emptySet()))
    assertEquals(mimir, MetricsStores.pick(found, setOf(vm.id)))
    assertEquals(prometheus, MetricsStores.pick(found, setOf(vm.id, mimir.id)))
    assertNull(MetricsStores.pick(found, setOf(vm.id, mimir.id, prometheus.id)))
  }

  @Test
  fun asksVmalertThenTheRulerOfMimirThenPrometheusForRules() {
    val vmalert = Integration(IntegrationKind.VMALERT, raw(""), ServiceRef("m", "vmalert-a", 8080))
    val mimir = Integration(IntegrationKind.MIMIR, raw(""), ServiceRef("m", "mimir-gateway", 80), Mimir.PATH_PREFIX)
    val prometheus = Integration(IntegrationKind.PROMETHEUS, raw(""), ServiceRef("m", "prometheus", 9090))
    val found = listOf(prometheus, mimir, vmalert)
    assertEquals(vmalert, MetricsStores.pick(found, emptySet(), MetricsStores.RULE_ENGINES))
    assertEquals(mimir, MetricsStores.pick(found, setOf(vmalert.id), MetricsStores.RULE_ENGINES))
    assertEquals(prometheus, MetricsStores.pick(found, setOf(vmalert.id, mimir.id), MetricsStores.RULE_ENGINES))
  }

  @Test
  fun aPrometheusThatStartsOffIsStillAskedForItsRules() {
    val mimir = Integration(IntegrationKind.MIMIR, raw(""), ServiceRef("m", "mimir-gateway", 80), Mimir.PATH_PREFIX)
    val prometheus = Integration(IntegrationKind.PROMETHEUS, raw(""), ServiceRef("m", "prometheus", 9090))
    val vmalert = Integration(IntegrationKind.VMALERT, raw(""), ServiceRef("m", "vmalert", 8080))
    assertEquals(listOf(vmalert, mimir, prometheus), MetricsStores.ruleEngines(listOf(prometheus, mimir, vmalert), setOf(prometheus.id)))
    assertEquals(listOf(prometheus), MetricsStores.ruleEngines(listOf(prometheus, mimir), setOf(prometheus.id, mimir.id)))
    assertEquals("a lone Prometheus is off by choice", emptyList<Integration>(), MetricsStores.ruleEngines(listOf(prometheus), setOf(prometheus.id)))
  }

  @Test
  fun prometheusStartsOffNextToMimir() {
    val mimir = Integration(IntegrationKind.MIMIR, raw(""), ServiceRef("m", "mimir-gateway", 80), Mimir.PATH_PREFIX)
    val prometheus = Integration(IntegrationKind.PROMETHEUS, raw(""), ServiceRef("m", "prometheus", 9090))
    assertEquals(listOf(prometheus), MetricsStores.offAtFirst(listOf(mimir, prometheus)))
    assertEquals(emptyList<Integration>(), MetricsStores.offAtFirst(listOf(prometheus)))
    assertEquals(emptyList<Integration>(), MetricsStores.offAtFirst(listOf(mimir)))
  }

  // On real time: virtual time would end the timeout of Prom.range before the answer.
  @Test
  fun namesTheTenantOnEveryQuery() = runBlocking {
    server.enqueue(MockResponse(body = """{"status":"success","data":{"resultType":"matrix","result":[]}}"""))
    val mimir = Mimir.withTenant(Integration(IntegrationKind.MIMIR, raw("gateway"), ServiceRef("mimir", "mimir-gateway", 80), Mimir.PATH_PREFIX), "team-a")
    Prom(kube(), mimir).range("up", Duration.ofHours(1))
    val request = server.takeRequest()
    assertEquals("team-a", request.headers["X-Scope-OrgID"])
    assertTrue(request.target, request.target.startsWith("/api/v1/namespaces/mimir/services/mimir-gateway:80/proxy/prometheus/api/v1/query_range?query=up&"))
  }

  @Test
  fun sendsNoTenantToOtherStores() = runBlocking {
    server.enqueue(MockResponse(body = """{"status":"success","data":{"resultType":"matrix","result":[]}}"""))
    val vm = Mimir.withTenant(Integration(IntegrationKind.VICTORIA_METRICS, raw("single node"), ServiceRef("m", "vmsingle-a", 8429)), "team-a")
    Prom(kube(), vm).range("up", Duration.ofHours(1))
    assertNull(server.takeRequest().headers["X-Scope-OrgID"])
  }

  @Test
  fun tellsWhatMimirSaysOfARequestWithoutTenant() = runBlocking {
    server.enqueue(MockResponse(code = 401, body = "no org id\n"))
    val error = runCatching { Prom(kube(), Integration(IntegrationKind.MIMIR, raw(""), ServiceRef("m", "mimir", 8080), Mimir.PATH_PREFIX)).range("up", Duration.ofHours(1)) }.exceptionOrNull()
    assertEquals("HTTP 401: no org id", error?.message)
  }

  @Test
  fun keepsTheTenantOutOfTheIdTheSwitchIsStoredUnder() {
    val mimir = Integration(IntegrationKind.MIMIR, raw(""), ServiceRef("m", "mimir", 8080), Mimir.PATH_PREFIX)
    assertEquals(mimir.id, Mimir.withTenant(mimir, "team-a").id)
  }

  @Test
  fun acceptsWhatMimirAcceptsAsATenant() {
    assertEquals("anonymous", Mimir.tenant(""))
    assertEquals("anonymous", Mimir.tenant("   "))
    assertEquals("team-a", Mimir.tenant(" team-a "))
    assertEquals("team-a|team-b", Mimir.tenant("team-a|team-b"))
    assertEquals("a_b.c!*'()", Mimir.tenant("a_b.c!*'()"))
    assertNull(Mimir.tenant("team a"))
    assertNull(Mimir.tenant("équipe"))
    assertNull(Mimir.tenant("a/b"))
    assertNull(Mimir.tenant("a||b"))
    assertNull(Mimir.tenant(".."))
    assertNull(Mimir.tenant("x".repeat(151)))
  }
}
