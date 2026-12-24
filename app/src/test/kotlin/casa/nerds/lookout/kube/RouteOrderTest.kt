package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** Two HTTPRoutes that match the same requests: the Gateway API has the older one answer. */
class RouteOrderTest {
  @get:Rule val server = FakeServer()

  private fun path(value: String, more: String = "") = """{"matches":[{"path":{"type":"PathPrefix","value":"$value"}$more}],"backendRefs":[{"name":"web","port":80}]}"""

  private fun route(namespace: String, created: String, vararg rules: String, hosts: String = """"shop.example.com"""", parent: String = """{"name":"edge","namespace":"infra"}""", accepted: String = "True", name: String = "web") =
    Json.parseToJsonElement(
        """{"metadata":{"namespace":"$namespace","name":"$name","creationTimestamp":"$created"},"spec":{"hostnames":[$hosts],"parentRefs":[$parent],"rules":[${rules.joinToString(",")}]},
        "status":{"parents":[{"parentRef":$parent,"conditions":[{"type":"Accepted","status":"$accepted"},{"type":"ResolvedRefs","status":"True"}]}]}}"""
      )
      .jsonObject

  private val old = "2026-01-01T00:00:00Z"
  private val new = "2026-12-01T00:00:00Z"

  private fun page(route: JsonObject, vararg others: JsonObject) = GatewayPages.route("HTTPRoute", route, others = others.toList() + route)

  @Test
  fun aRouteAnOlderOneMatchesTheSameAsGetsNoRequest() {
    val page = page(route("shop-next", new, path("/")), route("shop", old, path("/")))
    val said = "Its requests go to shop/web, an older route that matches the same"
    assertEquals("Gets no request", page.headline?.en())
    assertEquals(said, page.problem?.en())
    assertEquals(PageHealth.WARN, page.health)
    assertEquals("told once", "→ web:80", page.entries.single().detail?.en())
    assertEquals(Ref("HTTPRoute", "shop", "web", GatewayPages.GROUP), page.links.last().second)
    // The older one keeps them all.
    assertEquals("Accepted", page(route("shop", old, path("/")), route("shop-next", new, path("/"))).headline?.en())
  }

  @Test
  fun withARouteForEachRuleTheRulesSayWhichOne() {
    val page = page(route("shop-next", new, path("/"), path("/cart")), route("shop", old, path("/")), route("cart", old, path("/cart")))
    assertEquals("Its requests go to shop/web, cart/web, older routes that match the same", page.problem?.en())
    assertEquals(listOf("shop/web", "cart/web").map { "→ web:80\nIts requests go to $it, an older route that matches the same" }, page.entries.map { it.detail?.en() })
    assertEquals(true, page.entries.first().look)
  }

  @Test
  fun aRuleSaysThePartAnOlderRouteTakes() {
    val mine = route("shop-next", new, path("/"), path("/cart/"), hosts = """"shop.example.com","next.example.com"""")
    val page = page(mine, route("shop", old, path("/cart")))
    assertEquals("Accepted", page.headline?.en())
    assertEquals(listOf("→ web:80", "→ web:80\nshop.example.com/cart goes to shop/web, an older route that matches the same"), page.entries.map { it.detail?.en() })
  }

  @Test
  fun whatDoesNotMatchTheSameTakesNothing() {
    val mine = route("shop-next", new, path("/"))
    val https = """{"name":"edge","namespace":"infra","sectionName":"https"}"""
    val cases =
      mapOf(
        "a longer path" to route("shop", old, path("/cart")),
        "a header more" to route("shop", old, path("/", ""","headers":[{"name":"x-canary","value":"true"}]""")),
        "another host" to route("shop", old, path("/"), hosts = """"www.example.com""""),
        "another Gateway" to route("shop", old, path("/"), parent = """{"name":"other","namespace":"infra"}"""),
        "one listener of the Gateway" to route("shop", old, path("/"), parent = https),
        "a route its Gateway refused" to route("shop", old, path("/"), accepted = "False"),
        "a route without a date" to route("shop", "", path("/")),
      )
    for ((what, other) in cases) assertNull(what, RouteOrder.taken(mine, listOf(other)).single())
    assertEquals("the whole Gateway covers one of its listeners", true, RouteOrder.taken(route("shop-next", new, path("/"), parent = https), listOf(route("shop", old, path("/")))).single()?.all)
  }

  @Test
  fun madeAtTheSameTimeTheFirstByNameAnswers() {
    val a = route("shop", old, path("/"), name = "a")
    val b = route("shop", old, path("/"), name = "b")
    assertNull(RouteOrder.taken(a, listOf(a, b)).single())
    assertEquals(listOf("a"), RouteOrder.taken(b, listOf(a, b)).single()?.by?.map { it.name })
  }

  @Test
  fun theOtherRoutesOfTheClusterAreReadWithThePage() = runTest {
    val mine = route("shop-next", new, path("/"))
    server.dispatcher = { r ->
      if (r.url.encodedPath == "/apis/gateway.networking.k8s.io/v1/httproutes") MockResponse(body = """{"items":[$mine,${route("shop", old, path("/"))}]}""") else MockResponse(code = 404)
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val page = GatewayPages.of("HTTPRoute", mine, GatewayReads.related(kube, "HTTPRoute", mine) { _, _ -> "v1" })
    assertEquals("Gets no request", page?.headline?.en())
  }
}
