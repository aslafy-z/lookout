package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.PageObject
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutedByTest {
  private val now = Instant.parse("2026-12-25T12:00:00Z")

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun path(path: String, service: String) = """{"path":"$path","backend":{"service":{"name":"$service","port":{"number":80}}}}"""

  private fun ingress(spec: String) = json("""{"metadata":{"namespace":"shop","name":"front"},"spec":{$spec}}""")

  /** A route of [namespace] to [backends], taken by its gateway unless it was [refused] long ago. */
  private fun route(backends: String, kind: String = "HTTPRoute", namespace: String = "shop", spec: String = """"hostnames":["shop.example.com"],""", matches: String = "", refused: Boolean = false): GatewayPages.Obj {
    val said = """{"type":"Accepted","status":"${if (refused) "False" else "True"}","reason":"${if (refused) "NotAllowedByListeners" else "Accepted"}","lastTransitionTime":"2026-12-01T00:00:00Z"}"""
    return GatewayPages.Obj(
      kind,
      json(
        """{"metadata":{"namespace":"$namespace","name":"web","creationTimestamp":"2026-12-01T00:00:00Z"},"spec":{"parentRefs":[{"name":"main"}],$spec"rules":[{$matches"backendRefs":[$backends]}]},
        "status":{"parents":[{"parentRef":{"name":"main"},"conditions":[$said]}]}}"""
      ),
    )
  }

  private fun said(route: GatewayPages.Obj, service: String = "web"): String? = RoutedBy.route(route, "shop", service, now)?.detail?.en()

  @Test
  fun anIngressSaysTheAddressesItTakesForTheService() {
    val obj = ingress(""""tls":[{"hosts":["shop.example.com"]}],"rules":[{"host":"shop.example.com","http":{"paths":[${path("/", "web")},${path("/cart", "web")},${path("/api", "api")}]}}]""")
    val line = RoutedBy.ingress(obj, "web")!!
    assertEquals("front", line.title)
    assertEquals("Ingress · shop.example.com, shop.example.com/cart", line.detail?.en())
    assertEquals("https://shop.example.com", line.url)
    assertEquals(Ref("Ingress", "shop", "front"), line.target)
    assertEquals("Ingress · shop.example.com/api", RoutedBy.ingress(obj, "api")?.detail?.en())
    assertNull(RoutedBy.ingress(obj, "db"))
    val rest = ingress(""""defaultBackend":{"service":{"name":"web","port":{"number":80}}},"rules":[{"http":{"paths":[${path("/any", "web")}]}}]""")
    assertEquals("Ingress · */any, defaultBackend", RoutedBy.ingress(rest, "web")?.detail?.en())
    assertNull("no host to open", RoutedBy.ingress(rest, "web")?.url)
    val many = ingress(""""rules":[{"host":"a.example.com","http":{"paths":[${(1..5).joinToString { path("/$it", "web") }}]}}]""")
    assertEquals("Ingress · a.example.com/1, a.example.com/2, a.example.com/3 +2", RoutedBy.ingress(many, "web")?.detail?.en())
  }

  @Test
  fun aRouteSaysWhatItSendsAndWhatHoldsItBack() {
    val matches = """"matches":[{"path":{"type":"PathPrefix","value":"/cart"}}],"""
    assertEquals("HTTPRoute · shop.example.com/cart", said(route("""{"name":"web","port":80}""", matches = matches)))
    assertEquals("HTTPRoute · *", said(route("""{"name":"web","port":80}""", spec = "")))
    assertEquals("TCPRoute", said(route("""{"name":"web","port":80}""", kind = "TCPRoute", spec = "")))
    assertNull("another Service", said(route("""{"name":"web","port":80}"""), service = "api"))
    assertNull("another namespace", said(route("""{"name":"web","namespace":"apps","port":80}""")))
    assertNull("another kind", said(route("""{"group":"example.com","kind":"Bucket","name":"web"}""")))
    assertEquals("HTTPRoute · edge · shop.example.com", said(route("""{"name":"web","namespace":"shop","port":80}""", namespace = "edge")))
    assertEquals("HTTPRoute · shop.example.com · weight 0", said(route("""{"name":"web","port":80,"weight":0},{"name":"next","port":80,"weight":1}""")))
    val refused = RoutedBy.route(route("""{"name":"web","port":80}""", refused = true), "shop", "web", now)!!
    assertEquals(false, refused.ok)
    assertTrue(refused.detail?.en(), refused.detail?.en().orEmpty().startsWith("HTTPRoute · shop.example.com\nmain: "))
  }

  private val asked = CopyOnWriteArrayList<String>()
  private val served = mutableMapOf<String, String>()

  /** The answer for what is not [served]: the kind is not there (404), or is refused (403). */
  private var missing = 404

  private fun read(vararg found: Integration, discovered: Boolean = true, versionOf: VersionOf = { group, kind -> KnownVersions.of(group, kind)?.versions?.first() }): EntryList? {
    val server = FakeServer()
    server.dispatcher = { request ->
      asked += request.url.encodedPath
      served[request.url.encodedPath]?.let { MockResponse(body = """{"items":[$it]}""") } ?: MockResponse(code = missing, body = """{"kind":"Status","code":$missing}""")
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val of = PageObject("", "Service", "shop", "web", found.toList(), discovered) { json("{}") }
    return runBlocking { withTimeout(10_000) { RoutedBy.read(kube, of, versionOf) } }
  }

  /** A route of another namespace is asked for only where a grant lets it in. */
  @Test
  fun aServiceListsWhatSendsItTraffic() {
    val gateways = "/apis/gateway.networking.k8s.io/v1/namespaces"
    val gateway = Integration(IntegrationKind.GATEWAY_API, raw(GatewayPages.GROUP))
    served["/apis/networking.k8s.io/v1/namespaces/shop/ingresses"] = ingress(""""rules":[{"host":"old.example.com","http":{"paths":[${path("/", "web")}]}}]""").toString()
    assertEquals(listOf("Ingress · old.example.com"), read()?.entries?.map { it.detail?.en() })
    assertEquals("no Gateway API on this cluster", 1, asked.size)
    served["$gateways/shop/httproutes"] = route("""{"name":"web","port":80}""").json.toString()
    served["$gateways/edge/httproutes"] = route("""{"name":"web","namespace":"shop","port":80}""", namespace = "edge").json.toString()
    assertEquals(listOf("Ingress · old.example.com", "HTTPRoute · shop.example.com"), read(gateway)?.entries?.map { it.detail?.en() })
    val from = """"from":[{"group":"gateway.networking.k8s.io","kind":"HTTPRoute","namespace":"edge"}]"""
    served["$gateways/shop/referencegrants"] = """{"metadata":{"namespace":"shop","name":"other"},"spec":{$from,"to":[{"group":"","kind":"Service","name":"api"}]}}"""
    assertEquals("the grant is for another Service", 2, read(gateway)?.entries?.size)
    served["$gateways/shop/referencegrants"] = """{"metadata":{"namespace":"shop","name":"all"},"spec":{$from,"to":[{"group":"","kind":"Service"}]}}"""
    assertEquals(listOf("Ingress · old.example.com", "HTTPRoute · shop.example.com", "HTTPRoute · edge · shop.example.com"), read(gateway)?.entries?.map { it.detail?.en() })
    served.clear()
    served["/apis/networking.k8s.io/v1/namespaces/shop/ingresses"] = ""
    assertNull("nothing sends it traffic", read(gateway))
  }

  @Test
  fun aKindThatCouldNotBeReadIsToldAndNotTakenForNone() {
    missing = 403
    val gateway = Integration(IntegrationKind.GATEWAY_API, raw(GatewayPages.GROUP))
    assertEquals(listOf("Ingress"), read()?.unread)
    served["/apis/networking.k8s.io/v1/namespaces/shop/ingresses"] = ingress(""""rules":[{"host":"old.example.com","http":{"paths":[${path("/", "web")}]}}]""").toString()
    val list = read(gateway)!!
    assertEquals(listOf("Ingress · old.example.com"), list.entries.map { it.detail?.en() })
    assertEquals(GatewayPages.ROUTE_KINDS + "ReferenceGrant", list.unread)
  }

  @Test
  fun theRoutesAreAskedForBeforeTheIntegrationsAreKnown() {
    val gateways = "/apis/gateway.networking.k8s.io/v1/namespaces/shop"
    served["/apis/networking.k8s.io/v1/namespaces/shop/ingresses"] = ""
    assertNull("the cluster serves none of these kinds", read(discovered = false, versionOf = { _, _ -> null }))
    assertEquals(1, asked.size)
    served["$gateways/httproutes"] = route("""{"name":"web","port":80}""").json.toString()
    assertEquals(listOf("HTTPRoute · shop.example.com"), read(discovered = false)?.entries?.map { it.detail?.en() })
    var tries = 0
    val list = read(discovered = false) { _, _ -> tries += 1; throw IOException("no answer") }!!
    assertEquals(GatewayPages.ROUTE_KINDS + listOf("IngressRoute", "IngressRouteTCP", "IngressRouteUDP", "TraefikService"), list.unread)
    assertEquals("once for each integration", 2, tries)
    val newer = Integration(IntegrationKind.GATEWAY_API, raw("v2"), unread = true)
    assertEquals("served at no version known here", GatewayPages.ROUTE_KINDS, read(newer)?.unread)
  }
}
