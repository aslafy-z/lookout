package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.text.raw
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OperatedTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun kube() = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient())

  private fun obj(name: String, spec: String = "{}"): JsonObject = Json.parseToJsonElement("""{"metadata":{"namespace":"monitoring","name":"$name"},"spec":$spec}""").jsonObject

  @Test
  fun anObjectGivesTheWayToItsApi() {
    assertEquals(Operated(IntegrationKind.PROMETHEUS, "monitoring", "k8s"), Operated.of(IntegrationKind.PROMETHEUS, obj("k8s")))
    assertEquals("/prometheus", Operated.prefix(obj("k8s", """{"routePrefix":"/prometheus/"}""")))
    assertEquals("/a/b", Operated.prefix(obj("k8s", """{"routePrefix":"a/b"}""")))
    assertEquals("the root is no prefix", "", Operated.prefix(obj("k8s", """{"routePrefix":"/"}""")))
    assertTrue(Operated.https(obj("k8s", """{"web":{"tlsConfig":{"cert":{}}}}""")))
    assertTrue(Operated.https(obj("main", """{"webConfig":{"tls_server_config":{}}}""")))
    assertEquals(false, Operated.https(obj("k8s", """{"web":{"pageTitle":"x"}}""")))
  }

  @Test
  fun aPrefixThatIsNoPlainPathIsLeftOut() {
    for (prefix in listOf("/a/../b", "/a?b=c", "/a#b", "/a b", "//")) assertEquals(prefix, "", Operated.prefix(obj("k8s", """{"routePrefix":"$prefix"}""")))
  }

  @Test
  fun theObjectsOfBothOperatorsAreReadAtTheVersionsServed() {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val target = request.target.orEmpty()
          return when {
            target.startsWith("/apis/monitoring.coreos.com/v1/prometheuses") -> MockResponse(body = """{"items":[{"metadata":{"namespace":"monitoring","name":"k8s"},"spec":{"routePrefix":"/prometheus"}}]}""")
            target.startsWith("/apis/operator.victoriametrics.com/v1beta1/vmalertmanagers") -> MockResponse(body = """{"items":[{"metadata":{"namespace":"vm","name":"main"},"spec":{}}]}""")
            else -> MockResponse(code = 404)
          }
        }
      }
    val versions = mapOf("monitoring.coreos.com" to listOf("v1"), "operator.victoriametrics.com" to listOf("v1", "v1beta1"))
    // The kind Alertmanager is not served here: it leaves the others.
    assertEquals(listOf(Operated(IntegrationKind.PROMETHEUS, "monitoring", "k8s", "/prometheus"), Operated(IntegrationKind.ALERTMANAGER, "vm", "main")), runBlocking { Operated.read(kube(), versions) })
    assertEquals("no operator, nothing asked", emptyList<Operated>(), runBlocking { Operated.read(kube(), mapOf("apps" to listOf("v1"))) })
  }

  @Test
  fun aScraperIsAskedWhereItsObjectSays() {
    assertEquals(listOf("/api/v1/namespaces/monitoring/pods/prometheus-k8s-0:9090/proxy"), MonitoringReads.shards(obj("k8s"), "prometheus", "Prometheus").map { it.base })
    assertEquals(
      listOf("/api/v1/namespaces/monitoring/pods/https:prometheus-k8s-0:9090/proxy/prom", "/api/v1/namespaces/monitoring/pods/https:prometheus-k8s-shard-1-0:9090/proxy/prom"),
      MonitoringReads.shards(obj("k8s", """{"shards":2,"routePrefix":"/prom","web":{"tlsConfig":{}}}"""), "prometheus", "Prometheus").map { it.base },
    )
    assertEquals("a number no one means", 100, MonitoringReads.shards(obj("k8s", """{"shards":2147483647}"""), "prometheus", "Prometheus").size)
  }

  @Test
  fun alertsAndSilencesGoThroughThePrefixOfTheirAlertmanager() = runBlocking {
    server.enqueue(MockResponse(body = "[]"))
    server.enqueue(MockResponse(body = "[]"))
    val am = Integration(IntegrationKind.ALERTMANAGER, raw(""), ServiceRef("monitoring", "alertmanager-operated", 9093), "/am")
    Integrations.alerts(kube(), am)
    Integrations.silences(kube(), am)
    val base = "/api/v1/namespaces/monitoring/services/alertmanager-operated:9093/proxy/am/api/v2"
    assertEquals("$base/alerts?active=true&silenced=true&inhibited=true", server.takeRequest().target)
    assertEquals("$base/silences", server.takeRequest().target)
    assertEquals("$base/silence/0f9d3f0e-6a6b-4b43-8f0a-1f0f6f1f0a11", Silences.request(am, AlertWrite.Expire("0f9d3f0e-6a6b-4b43-8f0a-1f0f6f1f0a11")).path)
  }

  @Test
  fun aVmagentIsAskedAtAPortNumberOnly() {
    fun base(port: String?) =
      MonitoringReads.vmagent(kotlinx.serialization.json.Json.parseToJsonElement("""{"metadata":{"namespace":"monitoring","name":"vm"},"spec":{${port?.let { "\"port\":\"$it\"" }.orEmpty()}}}""") as kotlinx.serialization.json.JsonObject)!!.base
    val default = "/api/v1/namespaces/monitoring/services/vmagent-vm:8429/proxy"
    assertEquals(default, base(null))
    assertEquals("/api/v1/namespaces/monitoring/services/vmagent-vm:9000/proxy", base("9000"))
    for (port in listOf("1/proxy/../../x", "0", "65536", "http")) assertEquals(port, default, base(port))
  }
}
