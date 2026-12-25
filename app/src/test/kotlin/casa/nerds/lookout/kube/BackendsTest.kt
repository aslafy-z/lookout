package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** What an Ingress and a route say of the Services behind them. */
class BackendsTest {
  private val server = MockWebServer()
  private val answers = mutableMapOf<String, MockResponse>()
  private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())

  @Before
  fun start() {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          asked += request.target
          return answers[request.target] ?: MockResponse(code = 404, body = """{"kind":"Status","code":404,"reason":"NotFound"}""")
        }
      }
    server.start()
  }

  @After fun stop() = server.close()

  private fun kube() = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient()) { emptyList() }

  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private fun ref(name: String) = Ref("Service", "media", name)

  /** The Service [name] on ports 80, named "http", and 9090, with an endpoint for each of [ready]. */
  private fun service(name: String, vararg ready: Boolean, selector: String = """"selector":{"app":"$name"},""") {
    answers["/api/v1/namespaces/media/services/$name"] = MockResponse(body = """{"spec":{$selector"ports":[{"name":"http","port":80},{"name":"metrics","port":9090}]}}""")
    val endpoints = ready.mapIndexed { i, r -> """{"addresses":["10.0.0.$i"],"conditions":{"ready":$r}}""" }
    answers[slicesOf(name)] = MockResponse(body = """{"items":[{"ports":[{"name":"http","port":8080},{"name":"metrics","port":9090}],"endpoints":[${endpoints.joinToString(",")}]}]}""")
  }

  private fun slicesOf(name: String) = EndpointSlices.listPath("v1", "media", name)

  private suspend fun read(vararg names: String) = Backends.read(kube(), names.map(::ref)) { _, _ -> "v1" }

  @Test
  fun eachServiceIsReadOnceWithItsEndpoints() = runTest {
    service("web", true, true)
    service("api", false, false)
    val read = read("web", "api", "web", "gone")
    assertEquals(listOf("2 of 2 endpoints ready", "0 of 2 endpoints ready", "Service not found"), listOf("web", "api", "gone").map { read[ref(it)]?.state?.headline?.en() })
    assertEquals(listOf(true, false, false), listOf("web", "api", "gone").map { read[ref(it)]?.ready })
    assertEquals(asked.distinct().sorted(), asked.sorted())
  }

  @Test
  fun aServiceThatCouldNotBeReadIsLeftOut() = runTest {
    service("web", true)
    answers["/api/v1/namespaces/media/services/web"] = MockResponse(code = 403, body = """{"kind":"Status","code":403}""")
    service("api", true)
    answers[slicesOf("api")] = MockResponse(code = 403, body = """{"kind":"Status","code":403}""")
    service("db", true)
    assertEquals(setOf(ref("db")), read("web", "api", "db").keys)
  }

  private val paths =
    """{"metadata":{"namespace":"media"},"spec":{"rules":[{"host":"tv.lab","http":{"paths":[
      {"path":"/","backend":{"service":{"name":"web","port":{"name":"http"}}}},
      {"path":"/api","backend":{"service":{"name":"api","port":{"number":80}}}}]}}]}}"""

  private suspend fun ingress(obj: String) = json(obj).let { o -> IngressPages.page(o, IngressPages.related(kube(), o) { _, _ -> "v1" }) }

  @Test
  fun anIngressSaysWhatAnswersBehindEachPathAndTheWorstLeads() = runTest {
    service("web", true)
    service("api", false, false)
    val page = ingress(paths)
    assertEquals(listOf("→ web:http · 1 of 1 endpoints ready", "→ api:80 · 0 of 2 endpoints ready"), page.entries.map { it.detail?.en() })
    assertEquals(listOf(true, false), page.entries.map { it.ok })
    assertEquals("api: 0 of 2 endpoints ready", page.headline?.en())
    assertEquals("No ready pod behind this Service: connections to it fail.", page.problem?.en())
    assertEquals("the other path answers", PageHealth.WARN, page.health)
    service("web", false)
    assertEquals("none answers", PageHealth.FAIL, ingress(paths).health)
  }

  @Test
  fun anIngressWhoseServicesAllAnswerSaysNothingMore() = runTest {
    service("web", true)
    service("api", true, false)
    val page = ingress(paths)
    assertEquals(listOf(true, true), page.entries.map { it.ok })
    assertNull(page.headline)
    assertNull(page.health)
  }

  @Test
  fun aPortTheServiceDoesNotHaveIsTold() = runTest {
    service("web", true)
    service("api", true)
    val page = ingress(paths.replace("\"number\":80", "\"number\":8080"))
    assertEquals("→ api:8080 · the Service has no port 8080", page.entries.last().detail?.en())
    assertEquals(false, page.entries.last().ok)
    assertEquals("api: the Service has no port 8080", page.headline?.en())
  }

  @Test
  fun aNameOutsideTheClusterAndEndpointsKeptByHandAreToldAsTheyAre() = runTest {
    answers["/api/v1/namespaces/media/services/web"] = MockResponse(body = """{"spec":{"type":"ExternalName","externalName":"tv.example.com"}}""")
    service("api", selector = "")
    val page = ingress(paths)
    assertEquals(listOf("→ web:http · tv.example.com", "→ api:80 · No endpoint"), page.entries.map { it.detail?.en() })
    assertEquals(listOf(null, false), page.entries.map { it.ok })
    assertEquals("api: No endpoint", page.headline?.en())
  }

  @Test
  fun anIngressListsItsDefaultBackendAndSaysThatItHasNoAddress() = runTest {
    val alone = """{"metadata":{"namespace":"media"},"spec":{"defaultBackend":{"service":{"name":"web","port":{"number":80}}}}}"""
    val page = IngressPages.page(json(alone))
    assertEquals(listOf("defaultBackend" to "→ web:80"), page.entries.map { it.title to it.detail?.en() })
    assertEquals(ref("web"), page.entries.single().target)
    assertEquals(listOf("Class" to "none named: some controllers leave it alone", "Address" to "No controller gave it one", "TLS" to "no"), page.rows.map { (label, value) -> label.en() to value.en() })
    val given = IngressPages.page(json(alone.dropLast(1) + ""","status":{"loadBalancer":{"ingress":[{"ip":"192.0.2.7"}]}}}"""))
    assertEquals(listOf("192.0.2.7", "no"), given.rows.map { it.second.en() })
  }

  /** A route its gateway took, to web and api with [weight] on api. */
  private fun route(weight: Int = 1, accepted: String = "True") =
    json(
      """{"metadata":{"namespace":"media","name":"tv"},"spec":{"parentRefs":[{"name":"edge"}],"rules":[{"backendRefs":[{"name":"web","port":80},{"name":"api","port":80,"weight":$weight}]}]},
      "status":{"parents":[{"parentRef":{"name":"edge"},"conditions":[{"type":"Accepted","status":"$accepted","reason":"Said","message":"said"},{"type":"ResolvedRefs","status":"True"}]}]}}"""
    )

  private suspend fun page(route: JsonObject) = GatewayPages.of("HTTPRoute", route, GatewayReads.related(kube(), "HTTPRoute", route) { _, _ -> "v1" })!!

  @Test
  fun aRouteItsGatewayTookSaysThatNothingAnswersBehindIt() = runTest {
    service("web", true)
    service("api", false)
    val page = page(route())
    assertEquals(listOf("→ web:80 · 1 of 1 endpoints ready", "→ api:80 · weight 1 · 0 of 1 endpoints ready"), page.entries.map { it.detail?.en() })
    assertEquals(listOf(true, false), page.entries.map { it.ok })
    assertEquals("api: 0 of 1 endpoints ready", page.headline?.en())
    assertEquals("the headline says another thing", listOf("Gateway" to "edge: accepted · backends resolved"), page.rows.map { (label, value) -> label.en() to value.en() })
    assertEquals(PageHealth.WARN, page.health)
    assertEquals("what its gateway refuses comes first", "Not accepted", page(route(accepted = "False")).headline?.en())
  }

  @Test
  fun aBackendThatGetsNoTrafficIsNoTrouble() = runTest {
    service("web", true)
    service("api", false)
    val page = page(route(weight = 0))
    assertEquals("Accepted", page.headline?.en())
    assertEquals("said by the headline", listOf("Gateway" to "edge"), page.rows.map { (label, value) -> label.en() to value.en() })
    assertEquals(listOf(true, null), page.entries.map { it.ok })
  }
}
