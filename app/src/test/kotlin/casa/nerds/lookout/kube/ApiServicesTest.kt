package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApiServicesTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun api(name: String, service: String?, available: String = "False", since: String = "2026-12-24T11:00:00Z", message: String = "no endpoint"): String {
    val spec = service?.let { """{"service":{"namespace":"kube-system","name":"$it","port":443}}""" } ?: "{}"
    return """{"metadata":{"name":"$name"},"spec":$spec,"status":{"conditions":[{"type":"Available","status":"$available","reason":"MissingEndpoints","message":"$message","lastTransitionTime":"$since"}]}}"""
  }

  private fun down(vararg apis: String): List<AttentionItem.ApiDown> = ApiServices.down(apis.map { Json.parseToJsonElement(it).jsonObject }, now)

  @Test
  fun anApiWhoseServiceDoesNotAnswerIsListed() {
    assertEquals(listOf(AttentionItem.ApiDown("v1beta1.metrics.k8s.io", emptyList(), "kube-system/metrics-server", "no endpoint")), down(api("v1beta1.metrics.k8s.io", "metrics-server")))
  }

  @Test
  fun theApisOfOneServiceAreOneItem() {
    val items = down(api("v1beta1.external.metrics.k8s.io", "adapter"), api("v1beta1.custom.metrics.k8s.io", "adapter"), api("v1beta1.metrics.k8s.io", "metrics-server"))
    assertEquals(listOf("v1beta1.custom.metrics.k8s.io" to listOf("v1beta1.external.metrics.k8s.io"), "v1beta1.metrics.k8s.io" to emptyList()), items.map { it.name to it.others })
  }

  @Test
  fun anApiThatAnswersOrIsTheServersOwnOrMayBeRestartingIsNot() {
    val listed =
      down(
        api("v1.answers.example.com", "answers", available = "True"),
        api("v1.apps", null),
        api("v1.restarting.example.com", "restarting", since = "2026-12-24T11:58:00Z"),
        api("v1.down.example.com", "down"),
      )
    assertEquals(listOf("v1.down.example.com"), listed.map { it.name })
  }

  private fun page(api: String, vararg all: String): KindPage = ApiServices.page(json(api), all.map(::json), now)

  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private fun same(name: String, detail: String?, ok: Boolean) = EntryEn(name, detail, ok, Ref("APIService", null, name, "apiregistration.k8s.io"))

  @Test
  fun thePageOfOneThatDoesNotAnswerLeadsToItsServiceAndNamesTheOthersOfIt() {
    val down = api("v1beta1.custom.metrics.k8s.io", "adapter")
    val page = page(down, down, api("v1beta1.external.metrics.k8s.io", "adapter"), api("v1beta2.custom.metrics.k8s.io", "adapter", available = "True"), api("v1beta1.metrics.k8s.io", "metrics-server"))
    assertEquals("Does not answer", page.en().headline)
    assertEquals("no endpoint", page.en().problem)
    assertEquals("No namespace can be deleted until it answers", page.found?.en())
    assertEquals(PageHealth.FAIL, page.health)
    assertEquals(listOf("svc" to Ref("Service", "kube-system", "adapter")), page.en().links)
    assertEquals(listOf("Other APIs of this Service" to listOf(same("v1beta1.external.metrics.k8s.io", "Does not answer", false), same("v1beta2.custom.metrics.k8s.io", null, true))), page.en().lists)
    assertEquals("it may be restarting", PageHealth.WARN, page(api("v1.shop.example.com", "shop", since = "2026-12-24T11:58:00Z")).health)
  }

  @Test
  fun thePageOfOneThatAnswersSaysWhoDoes() {
    val answers = page(api("v1beta1.metrics.k8s.io", "metrics-server", available = "True", message = "all checks passed"))
    assertEquals("Answers", answers.en().headline)
    assertNull(answers.problem)
    assertNull(answers.found)
    assertNull(answers.health)
    assertEquals(emptyList<Pair<String, List<EntryEn>>>(), answers.en().lists)
    val own = page(api("v1.apps", null, available = "True"), api("v1.batch", null, available = "True"))
    assertEquals(listOf("Answered by" to "the API server itself"), own.en().rows)
    assertEquals(emptyList<Pair<String, Ref>>(), own.en().links)
    assertEquals("the APIs of the server are not told as one Service's", emptyList<EntryList>(), own.lists)
  }

  @Test
  fun thePageSaysThatTheOthersCouldNotBeRead() = runTest {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    server.dispatcher = { MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""") }
    assertEquals(listOf(listOf("APIService")), ApiServices.page(kube, json(api("v1beta1.metrics.k8s.io", "metrics-server")), now).lists.map { it.unread })
    assertEquals("nothing to read for one of the server", emptyList<EntryList>(), ApiServices.page(kube, json(api("v1.apps", null)), now).lists)
  }

  @Test
  fun aListTheCredentialsMayNotReadTellsNothingAndAFailureIsOne() = runTest {
    val server = FakeServer()
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    var answer = MockResponse(body = """{"items":[${api("v1beta1.metrics.k8s.io", "metrics-server")}]}""")
    server.dispatcher = { r -> if (r.url.encodedPath == "/apis/apiregistration.k8s.io/v1/apiservices") answer else throw AssertionError("unexpected ${r.target}") }
    assertEquals(listOf("v1beta1.metrics.k8s.io"), ApiServices.read(kube, now).map { it.name })
    answer = MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden"}""")
    assertEquals(emptyList<AttentionItem.ApiDown>(), ApiServices.read(kube, now))
    answer = MockResponse(code = 500, body = """{"kind":"Status","code":500}""")
    assertEquals(500, runCatching { ApiServices.read(kube, now) }.exceptionOrNull().let { it as? KubeApiException }?.code)
  }
}
