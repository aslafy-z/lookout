package casa.nerds.lookout.integrations

import casa.nerds.lookout.integrations.TraefikPages.MIDDLEWARE
import casa.nerds.lookout.integrations.TraefikPages.ROUTE
import casa.nerds.lookout.integrations.TraefikPages.SERVICE
import casa.nerds.lookout.integrations.TraefikPages.TCP_ROUTE
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

/** What Now tells of Traefik: it writes no status, so a route it leaves out is told from what the route names. */
class TraefikNowTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")

  private fun obj(name: String, spec: String, namespace: String = "shop", meta: String = "") =
    Json.parseToJsonElement("""{"metadata":{"namespace":"$namespace","name":"$name"$meta},"spec":{$spec}}""").jsonObject

  private fun route(name: String, services: String, more: String = "", meta: String = "") =
    ROUTE to obj(name, """"routes":[{"match":"Host(`$name.example.com`)","services":[$services]$more}]""", meta = meta)

  private fun sent(name: String, more: String = "") = """{"name":"$name","port":80$more}"""

  private fun names(vararg names: String, within: Set<String>? = null) = TraefikNames(names.map { "shop" to it }.toSet(), within)

  /** The cluster has the Services web and api of the namespace shop. */
  private val services = mapOf("Service" to names("web", "api"))

  private fun told(vararg routes: Pair<String, JsonObject>, split: List<JsonObject> = emptyList(), names: Map<String, TraefikNames> = services): List<AttentionItem.OfModule> =
    TraefikModule.problems(TraefikLists(routes.toList(), split, names), now)

  private fun said(items: List<AttentionItem.OfModule>) = items.map { Triple(it.name, it.message.en(), it.failing) }

  @Test
  fun aRouteToAServiceThatIsMissingIsTold() {
    val items = told(route("fine", sent("web")), route("shop", sent("cart")))
    assertEquals(listOf(Triple("shop", "cart: Service not found", true)), said(items))
    // A snooze is kept by this id across versions of the app.
    assertEquals("IngressRoute|shop|shop|traefik", items.single().id.key)
  }

  @Test
  fun aRouteThatStillServesInPartIsAmber() {
    val tcp = TCP_ROUTE to obj("db", """"routes":[{"match":"HostSNI(`*`)","services":[${sent("web")},${sent("gone")}]}]""")
    val half = ROUTE to obj("half", """"routes":[{"match":"Host(`a.example.com`)","services":[${sent("web")}]},{"match":"Host(`b.example.com`)","services":[${sent("gone")}]}]""")
    assertEquals(listOf(Triple("half", "gone: Service not found", false), Triple("db", "gone: Service not found", false)), said(told(tcp, half)))
  }

  @Test
  fun whatWasJustMadeOrIsGoingIsNotTold() {
    val fresh = route("fresh", sent("cart"), meta = ""","creationTimestamp":"2026-12-24T23:58:00Z"""")
    val old = route("old", sent("cart"), meta = ""","creationTimestamp":"2026-12-24T23:50:00Z"""")
    val going = route("going", sent("cart"), meta = ""","deletionTimestamp":"2026-12-24T23:59:00Z"""")
    assertEquals(listOf("old"), told(fresh, old, going).map { it.name })
  }

  /** Nothing is said of what could not be read, nor of what another provider of Traefik has. */
  @Test
  fun onlyWhatIsKnownToBeMissingIsTold() {
    val away = route("away", sent("cart", ""","namespace":"apps""""))
    assertEquals(emptyList<Any>(), told(away, names = mapOf("Service" to names("web", within = setOf("shop")))))
    assertEquals(listOf("away"), told(away).map { it.name })
    assertEquals("Services that may not be listed", emptyList<Any>(), told(route("shop", sent("cart")), names = emptyMap()))
    val signedIn = route("shop", sent("web"), more = ""","middlewares":[{"name":"sign-in"}]""")
    assertEquals("Middlewares that may not be listed", emptyList<Any>(), told(signedIn))
    assertEquals(listOf(Triple("shop", "sign-in: Middleware not found", true)), said(told(signedIn, names = services + (MIDDLEWARE to names()))))
    val others = route("shop", """{"name":"api@internal","kind":"TraefikService"}""", more = ""","middlewares":[{"name":"auth@file"}]""")
    assertEquals(emptyList<Any>(), told(others, names = services + mapOf(MIDDLEWARE to names(), SERVICE to names())))
  }

  /** The route says it alone, whatever could be read. */
  @Test
  fun aPortBetweenQuotesIsTold() {
    val quoted = route("shop", """{"name":"web","port":"80"}""")
    assertEquals(listOf(Triple("shop", "web: port 80 is in quotes: Traefik looks for a port of that name", true)), said(told(quoted, names = emptyMap())))
  }

  @Test
  fun aTraefikServiceLeftOutStandsForItsRoutes() {
    val split = """{"name":"split","kind":"TraefikService"}"""
    val routes = arrayOf(route("one", split), route("two", split), route("three", "$split,${sent("gone")}"), route("fine", sent("web")))
    val items = told(*routes, split = listOf(obj("split", """"weighted":{"services":[${sent("web")},${sent("cart")}]}""")), names = services + (SERVICE to names("split")))
    assertEquals(listOf(Triple("split", "cart: Service not found", true), Triple("three", "gone: Service not found", true)), said(items))
    assertEquals(3, items.first().holds)
    assertEquals("one that has an item of its own is not told by another", listOf("one", "two").map { Subject(ROUTE, "shop", it) }, items.first().standsFor)
    assertEquals("a TraefikService that is missing is told on its route", listOf("split: TraefikService not found"), told(route("one", split), names = services + (SERVICE to names())).map { it.message.en() })
  }

  private val asked = CopyOnWriteArrayList<String>()

  /** What Now tells of a cluster that serves [lists], by path, and refuses the paths in [refused]. */
  private fun read(lists: Map<String, String>, refused: Set<String> = emptySet()): List<AttentionItem.OfModule> {
    asked.clear()
    val server = FakeServer()
    server.dispatcher = { request ->
      val path = request.url.encodedPath
      if ("authorization.k8s.io" in path) MockResponse(body = """{"status":{"allowed":true}}""")
      else {
        asked += path.substringAfterLast('/')
        if (path in refused) MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"forbidden"}""") else lists[path]?.let { MockResponse(body = it) } ?: MockResponse(code = 404, body = """{"kind":"Status","code":404}""")
      }
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val read = runBlocking { withTimeout(10_000) { TraefikModule.read(kube) { group, kind -> KnownVersions.of(group, kind)?.versions?.first() } } }
    return TraefikModule.problems(read, now)
  }

  @Test
  fun theClusterIsAskedForWhatTheRoutesNameAlone() {
    val traefik = "/apis/traefik.io/v1alpha1"
    val none = mapOf("$traefik/ingressroutes" to """{"items":[]}""", "$traefik/ingressroutetcps" to """{"items":[]}""", "$traefik/ingressrouteudps" to """{"items":[]}""")
    assertEquals(emptyList<Any>(), read(none))
    assertEquals(setOf("ingressroutes", "ingressroutetcps", "ingressrouteudps"), asked.toSet())
    val some = none + ("$traefik/ingressroutes" to """{"items":[${route("shop", sent("cart")).second},${route("fine", sent("web")).second}]}""")
    val cluster = some + ("/api/v1/services" to """{"kind":"ServiceList","apiVersion":"v1","items":[{"metadata":{"namespace":"shop","name":"web"},"spec":{}}]}""")
    assertEquals(listOf("shop"), read(cluster).map { it.name })
    assertEquals(setOf("ingressroutes", "ingressroutetcps", "ingressrouteudps", "services"), asked.toSet())
    assertEquals("refused Services say nothing against a route", emptyList<Any>(), read(cluster, refused = setOf("/api/v1/services")))
  }
}
