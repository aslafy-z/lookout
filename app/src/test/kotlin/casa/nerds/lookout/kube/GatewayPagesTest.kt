package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.GatewayPages.Obj
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pages of the Gateway API. `src/test/resources/gateway/` holds objects read from a kind
 * cluster with the CRDs of the experimental channel v1.7.0: a Gateway `edge` (gwfx-edge) with a
 * listener per protocol and its certificate in gwfx-certs, one route of each kind in gwfx-apps,
 * ReferenceGrants that let HTTPRoutes and TCPRoutes of gwfx-apps reach the Services of
 * gwfx-backend and the Gateway its certificate, and a GRPCRoute to gwfx-other that no grant
 * allows. Their status is what a controller writes, set by hand: kind runs none.
 */
class GatewayPagesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun fixture(name: String) = json(javaClass.getResource("/gateway/$name.json")!!.readText())

  private fun items(name: String, kind: String) = (fixture(name)["items"] as JsonArray).map { Obj(kind, it.jsonObject) }

  private val group = GatewayPages.GROUP
  private val backendGrant = fixture("referencegrant")
  private val certGrant = fixture("referencegrant-certs")
  private val routes = items("httproutes", "HTTPRoute") + items("grpcroutes", "GRPCRoute") + items("tlsroutes", "TLSRoute") + items("tcproutes", "TCPRoute") + items("udproutes", "UDPRoute")

  @Test
  fun anHttpRouteToAServiceOfAnotherNamespaceAGrantAllows() {
    val page = GatewayPages.route("HTTPRoute", fixture("httproute"), grants = mapOf("gwfx-backend" to listOf(backendGrant))).en()
    assertEquals("Accepted", page.headline)
    assertNull(page.problem)
    assertEquals(
      listOf(
        EntryEn("/api", "→ web:80 · weight 90", target = Ref("Service", "gwfx-apps", "web")),
        EntryEn("/api", "→ gwfx-backend/api:8080 · weight 10", target = Ref("Service", "gwfx-backend", "api")),
        EntryEn("/", "→ web:80", target = Ref("Service", "gwfx-apps", "web")),
      ),
      page.entries,
    )
    assertEquals(listOf("Hostname" to "web.lab.example", "Gateway" to "edge/https"), page.rows)
    assertEquals(mapOf("web.lab.example" to "https://web.lab.example"), page.urls)
  }

  @Test
  fun aBackendNoGrantAllowsIsRefusedOnItsRow() {
    val page = GatewayPages.route("HTTPRoute", fixture("httproute"), grants = mapOf("gwfx-backend" to emptyList())).en()
    val refused = page.entries.single { it.look }
    assertEquals("gwfx-backend", refused.target?.namespace)
    assertEquals("→ gwfx-backend/api:8080 · weight 10\nRefused: no ReferenceGrant in gwfx-backend allows HTTPRoutes of gwfx-apps", refused.detail)
    // The grant of another kind or namespace opens nothing for this route.
    assertTrue(GatewayPages.route("HTTPRoute", fixture("httproute"), grants = mapOf("gwfx-backend" to listOf(certGrant))).en().entries[1].look)
  }

  @Test
  fun aGrpcRouteTheGatewayRefusesSaysWhy() {
    val expected =
      EntryEn(
        "helloworld.Greeter/SayHello, helloworld.Greeter/* x-canary=true",
        "→ gwfx-other/grpc:50051\nRefused: no ReferenceGrant in gwfx-other allows GRPCRoutes of gwfx-apps (RefNotPermitted)",
        target = Ref("Service", "gwfx-other", "grpc"),
        look = true,
      )
    // Whether the grants of gwfx-other were read or not, the route says it is refused.
    for (grants in listOf(mapOf("gwfx-other" to emptyList()), emptyMap<String, List<JsonObject>?>(), mapOf("gwfx-other" to null))) {
      val page = GatewayPages.route("GRPCRoute", fixture("grpcroute"), grants = grants).en()
      assertEquals(expected, page.entries.single())
      assertEquals("Backends not resolved", page.headline)
      assertEquals("edge/http: accepted, backends not resolved (RefNotPermitted: Backend ref to Service gwfx-other/grpc not permitted by any ReferenceGrant)", page.problem)
      assertTrue("the problem says it", page.rows.none { it.first == "Gateway" })
      assertTrue(page.stats.isEmpty())
      assertTrue(page.urls.isEmpty())
    }
  }

  @Test
  fun tcpUdpAndTlsRoutesListTheirBackends() {
    val tcp = GatewayPages.route("TCPRoute", fixture("tcproute"), grants = mapOf("gwfx-backend" to listOf(backendGrant))).en()
    assertEquals(EntryEn("gwfx-backend/postgres:5432", target = Ref("Service", "gwfx-backend", "postgres")), tcp.entries.single())
    assertEquals("Accepted", tcp.headline)
    assertEquals(listOf("gateway" to Ref("Gateway", "gwfx-edge", "edge", group)), tcp.links)
    assertEquals(EntryEn("dns:53", target = Ref("Service", "gwfx-apps", "dns")), GatewayPages.route("UDPRoute", fixture("udproute")).en().entries.single())
    // No controller wrote the status of the TLSRoute.
    val tls = GatewayPages.route("TLSRoute", fixture("tlsroute")).en()
    assertEquals("No gateway", tls.headline)
    assertEquals(listOf("Hostname" to "secure.lab.example"), tls.rows)
    assertEquals(EntryEn("web:443", target = Ref("Service", "gwfx-apps", "web")), tls.entries.single())
    assertTrue(tls.urls.isEmpty())
  }

  @Test
  fun anOlderVersionOfARouteReadsTheSame() {
    val grants = mapOf("gwfx-backend" to listOf(backendGrant))
    assertEquals(GatewayPages.route("TCPRoute", fixture("tcproute"), grants = grants).en(), GatewayPages.route("TCPRoute", fixture("tcproute-v1alpha2"), grants = grants).en())
    assertEquals(GatewayPages.route("TLSRoute", fixture("tlsroute")).en(), GatewayPages.route("TLSRoute", fixture("tlsroute-v1alpha3")).en())
  }

  @Test
  fun fieldsLookoutDoesNotKnowChangeNothing() {
    val route = fixture("httproute")
    val spec = route["spec"]!!.jsonObject
    val rule = (spec["rules"] as JsonArray)[0].jsonObject
    val grown =
      JsonObject(
        route +
          ("spec" to JsonObject(spec + ("futureField" to JsonPrimitive("x")) + ("rules" to JsonArray(listOf(JsonObject(rule + ("sessionPersistence" to json("""{"type":"Cookie"}""")))) + (spec["rules"] as JsonArray).drop(1))))) +
          ("extra" to JsonPrimitive(1))
      )
    val grants = mapOf("gwfx-backend" to listOf(backendGrant))
    assertEquals(GatewayPages.route("HTTPRoute", route, grants = grants).en(), GatewayPages.route("HTTPRoute", grown, grants = grants).en())
    val gateway = fixture("gateway")
    assertEquals(GatewayPages.gateway(gateway, routes).en(), GatewayPages.gateway(JsonObject(gateway + ("spec" to JsonObject(gateway["spec"]!!.jsonObject + ("infrastructure" to json("""{"labels":{"a":"b"}}"""))))), routes).en())
  }

  @Test
  fun aGatewayListsTheRoutesOfEveryKindAttachedToIt() {
    val page = GatewayPages.gateway(fixture("gateway"), routes, mapOf("gwfx-certs" to listOf(certGrant))).en()
    assertEquals("Programmed", page.headline)
    assertEquals(listOf(Stat("5/5", "listeners ready"), Stat("5", "routes attached")), page.stats)
    val (title, rows) = page.lists.last()
    assertEquals("Routes", title)
    assertEquals(listOf("web", "greeter", "secure", "db", "dns"), rows.map { it.title })
    assertEquals(EntryEn("web", "HTTPRoute · gwfx-apps · web.lab.example", ok = true, target = Ref("HTTPRoute", "gwfx-apps", "web", group)), rows[0])
    assertEquals(false, rows[1].ok)
    assertEquals(
      "GRPCRoute · gwfx-apps · grpc.lab.example\naccepted, backends not resolved (RefNotPermitted: Backend ref to Service gwfx-other/grpc not permitted by any ReferenceGrant)",
      rows[1].detail,
    )
    assertEquals(EntryEn("secure", "TLSRoute · gwfx-apps · secure.lab.example · no status", target = Ref("TLSRoute", "gwfx-apps", "secure", group)), rows[2])
    assertEquals("TCPRoute · gwfx-apps", rows[3].detail)
    assertFalse(page.entries.any { it.look })
    assertEquals("Certificates" to Ref("Secret", "gwfx-certs", "wildcard"), page.lists.first().let { it.first to it.second.single().target })
  }

  @Test
  fun aGatewayWhoseCertificateNoGrantOpensNeedsALook() {
    val page = GatewayPages.gateway(fixture("gateway"), routes, mapOf("gwfx-certs" to emptyList())).en()
    val https = page.entries.single { it.title.startsWith("https") }
    assertTrue(https.look)
    assertEquals("*.lab.example · 1 route\nRefused: no ReferenceGrant in gwfx-certs allows Gateways of gwfx-edge", https.detail)
    // A Gateway of another namespace or name lists none of these routes.
    val other = GatewayPages.gateway(JsonObject(fixture("gateway") + ("metadata" to json("""{"name":"edge","namespace":"elsewhere"}"""))), routes).en()
    assertEquals("Routes" to emptyList<EntryEn>(), other.lists.last())
  }

  @Test
  fun aReferenceGrantSaysWhatItAllowsAndWhoUsesIt() {
    val page = GatewayPages.referenceGrant(backendGrant, routes).en()
    assertEquals(listOf("Allows" to "HTTPRoutes of gwfx-apps may point at Services here", "Allows" to "TCPRoutes of gwfx-apps may point at Services here"), page.rows)
    assertEquals("Used by 2 objects", page.headline)
    assertEquals(listOf(Stat("2", "used by"), Stat("2", "from")), page.stats)
    assertEquals(
      "Used by" to
        listOf(
          EntryEn("web", "HTTPRoute · gwfx-apps · → api:8080", target = Ref("HTTPRoute", "gwfx-apps", "web", group)),
          EntryEn("db", "TCPRoute · gwfx-apps · → postgres:5432", target = Ref("TCPRoute", "gwfx-apps", "db", group)),
        ),
      page.lists.single(),
    )
    // The GRPCRoute to gwfx-other is not let in by it.
    val certs = GatewayPages.referenceGrant(certGrant, routes + Obj("Gateway", fixture("gateway"))).en()
    assertEquals(listOf("Allows" to "Gateways of gwfx-edge may point at Secret wildcard here"), certs.rows)
    assertEquals(listOf(EntryEn("edge", "Gateway · gwfx-edge · → wildcard", target = Ref("Gateway", "gwfx-edge", "edge", group))), certs.lists.single().second)
    assertEquals("Not used", GatewayPages.referenceGrant(certGrant, routes).en().headline)
    // Nothing could be read: the page says what it allows only.
    val unread = GatewayPages.referenceGrant(backendGrant, null).en()
    assertNull(unread.headline)
    assertTrue(unread.lists.isEmpty())
  }

  @Test
  fun aGrantMatchesItsNamespaceKindAndName() {
    val ref = GatewayPages.CrossRef("Gateway", "gwfx-edge", "", "Secret", "gwfx-certs", "wildcard")
    assertTrue(GatewayPages.allows(certGrant, ref))
    assertFalse(GatewayPages.allows(certGrant, ref.copy(toName = "other")))
    assertFalse(GatewayPages.allows(certGrant, ref.copy(fromNamespace = "gwfx-apps")))
    assertFalse(GatewayPages.allows(certGrant, ref.copy(fromKind = "HTTPRoute")))
    assertFalse(GatewayPages.allows(certGrant, ref.copy(toNamespace = "gwfx-edge")))
    assertEquals(listOf(ref.copy(port = null)), GatewayPages.crossRefs("Gateway", fixture("gateway")))
  }

  @Test
  fun thePagesKnowTheVersionsTheyWereBuiltFor() {
    val catalog = ApiCatalog(ApiCatalog.fromAggregated(fixture("discovery"))!!)
    assertEquals(listOf("v1", "v1alpha2"), catalog.find("TCPRoute", group)!!.versions)
    assertEquals(listOf("v1", "v1beta1"), catalog.find("ReferenceGrant", group)!!.versions)
    for (kind in GatewayPages.ROUTE_KINDS + "Gateway" + "GatewayClass" + "ReferenceGrant") assertEquals(kind, "v1", catalog.version(group, kind))
    assertEquals("v1", catalog.version("discovery.k8s.io", "EndpointSlice"))
    // A known version is read even when a newer one is served first; one served only at versions the page does not know gets the plain page.
    assertEquals("v1alpha2", KnownVersions.pick(group, "TCPRoute", listOf("v2", "v1alpha2")))
    assertNull(KnownVersions.pick(group, "TCPRoute", listOf("v2")))
    assertEquals("v1alpha3", KnownVersions.pick(group, "TLSRoute", listOf("v1alpha3", "v1alpha2")))
    assertNull(KnownVersions.pick(group, "GRPCRoute", listOf("v1alpha2")))
  }

  @Test
  fun aKindOnlyAnOlderVersionServesIsInTheCatalog() {
    // As a Gateway API release before v1.5 serves TCPRoute: in v1alpha2 only.
    val doc = fixture("discovery")
    val gateway = (doc["items"] as JsonArray).map { it.jsonObject }.single { it["metadata"]!!.jsonObject["name"] == JsonPrimitive(group) }
    val versions = (gateway["versions"] as JsonArray).map { v ->
      val o = v.jsonObject
      if (o["version"] != JsonPrimitive("v1")) o
      else JsonObject(o + ("resources" to JsonArray((o["resources"] as JsonArray).filter { it.jsonObject["resource"] != JsonPrimitive("tcproutes") })))
    }
    val older = JsonObject(doc + ("items" to JsonArray(listOf(JsonObject(gateway + ("versions" to JsonArray(versions)))))))
    val tcp = ApiCatalog(ApiCatalog.fromAggregated(older)!!).find("TCPRoute", group)!!
    assertEquals("v1alpha2", tcp.type.version)
    assertEquals(listOf("v1alpha2"), tcp.versions)
    assertEquals("v1alpha2", ApiCatalog(ApiCatalog.fromAggregated(older)!!).version(group, "TCPRoute"))
  }

  @Test
  fun aGatewayWithAListenerWhoseCertificateIsMissing() {
    val page =
      GatewayPages.gateway(
        json(
          """{"metadata":{"namespace":"edge"},"spec":{"gatewayClassName":"cilium","listeners":[
          {"name":"http","port":80,"protocol":"HTTP"},
          {"name":"https","port":443,"protocol":"HTTPS","hostname":"*.lab","tls":{"certificateRefs":[{"name":"lab-tls"}]}}]},
          "status":{"addresses":[{"type":"IPAddress","value":"192.168.0.240"}],
          "conditions":[{"type":"Accepted","status":"True"},{"type":"Programmed","status":"True"}],
          "listeners":[{"name":"http","attachedRoutes":3,"conditions":[{"type":"Accepted","status":"True"},{"type":"Programmed","status":"True"},{"type":"Conflicted","status":"False"}]},
          {"name":"https","attachedRoutes":1,"conditions":[{"type":"ResolvedRefs","status":"False","reason":"InvalidCertificateRef","message":"Secret lab-tls not found"},{"type":"Programmed","status":"False","reason":"Invalid"}]}]}}"""
        )
      ).en()
    assertEquals("Programmed", page.headline)
    assertEquals("Listener https: ResolvedRefs False · InvalidCertificateRef: Secret lab-tls not found\nProgrammed False · Invalid", page.problem)
    assertEquals(listOf(Stat("1/2", "listeners ready", true), Stat("4", "routes attached")), page.stats)
    assertEquals(Entry("http · HTTP :80", "any host · 3 routes", ok = true), page.entries[0])
    assertEquals(false, page.entries[1].ok)
    assertEquals(listOf("class" to Ref("GatewayClass", null, "cilium", "gateway.networking.k8s.io")), page.links)
    assertEquals(EntryEn("*.lab", target = Ref("Secret", "edge", "lab-tls")), page.lists.single().second.single())
    // Its class is the first chip, and whether it is programmed the headline.
    assertEquals(listOf("Address" to "192.168.0.240"), page.rows)
  }

  /** A Gateway that serves, whose listener https has [host] and the certificates [secrets], each made for its names and with its days left. */
  private fun served(host: String?, vararg secrets: Pair<String, Pair<List<String>, Long>>): KindPage {
    val now = Instant.parse("2026-12-24T18:00:00Z")
    val refs = secrets.joinToString { """{"name":"${it.first}"}""" }
    val gateway =
      json(
        """{"metadata":{"namespace":"edge","name":"main"},"spec":{"listeners":[{"name":"https","port":443,"protocol":"HTTPS"${host?.let { ""","hostname":"$it"""" }.orEmpty()},"tls":{"certificateRefs":[$refs]}}]},
        "status":{"conditions":[{"type":"Accepted","status":"True"},{"type":"Programmed","status":"True"}],"listeners":[{"name":"https","attachedRoutes":1,"conditions":[{"type":"Programmed","status":"True"}]}]}}"""
      )
    val held = secrets.associate { (name, c) -> Ref("Secret", "edge", name) to HostTls.Held.Certificate(ServedCertificate(c.first, CertificateEnd(now.epochSecond + c.second * 86_400 + 3600, Duration.ofDays(14)))) }
    return GatewayPages.gateway(gateway, held = held, now = now)
  }

  private fun KindPage.certificates() = lists.single { it.key == "tls" }.entries.map { Triple(it.title, it.detail?.en(), it.ok) }

  @Test
  fun aListenerSaysWhenItsCertificateEnds() {
    val fine = served("tv.lab", "lab-tls" to (listOf("*.lab") to 40L))
    assertEquals(listOf(Triple("tv.lab", "ends in 40 d", true)), fine.certificates())
    assertNull(fine.problem)
    val any = served(null, "lab-tls" to (listOf("*.lab") to 40L))
    assertEquals("the names tell which one it is", listOf(Triple("https", "*.lab · ends in 40 d", true)), any.certificates())
  }

  @Test
  fun aCertificateAClientRefusesIsTheProblemOfTheGateway() {
    val over = served("tv.lab", "lab-tls" to (listOf("*.lab") to -3L))
    assertEquals("Certificate of tv.lab: ended 2 d ago" to PageHealth.FAIL, over.problem?.en() to over.health)
    assertEquals("Programmed", over.headline?.en())
    val other = served("tv.lab", "old" to (listOf("old.example") to 40L))
    assertEquals(listOf(Triple("tv.lab", "made for old.example", false)), other.certificates())
    val soon = served("tv.lab", "lab-tls" to (listOf("*.lab") to 5L))
    assertEquals("Certificate of tv.lab: ends in 5 d" to PageHealth.WARN, soon.problem?.en() to soon.health)
  }

  @Test
  fun oneOfSeveralCertificatesIsEnoughForAHost() {
    val page = served("tv.lab", "rsa" to (listOf("tv.lab") to 40L), "old" to (listOf("old.example") to 40L))
    assertEquals(listOf(Triple("tv.lab", "tv.lab · ends in 40 d", true), Triple("tv.lab", "old.example · ends in 40 d", true)), page.certificates())
    assertNull(page.problem)
  }

  @Test
  fun aGatewayNoControllerPickedUp() {
    val page = GatewayPages.gateway(json("""{"metadata":{"namespace":"edge"},"spec":{"gatewayClassName":"none","listeners":[{"name":"http","port":80,"protocol":"HTTP"}]}}""")).en()
    assertEquals("No status", page.headline)
    assertEquals(listOf(Stat("0/1", "listeners ready", true), Stat("0", "routes attached")), page.stats)
    assertNull(page.entries.single().ok)
    assertTrue(page.problem!!.startsWith("No controller"))
  }

  @Test
  fun gatewayClassesAcceptedOrNot() {
    val ok = GatewayPages.gatewayClass(json("""{"spec":{"controllerName":"io.cilium/gateway-controller"},"status":{"conditions":[{"type":"Accepted","status":"True"}]}}""")).en()
    assertEquals("Accepted", ok.headline)
    assertEquals("io.cilium/gateway-controller", ok.rows.single().second)
    val waiting = GatewayPages.gatewayClass(json("""{"spec":{"controllerName":"example.com/none"},"status":{"conditions":[{"type":"Accepted","status":"Unknown","reason":"Pending","message":"Waiting for controller"}]}}""")).en()
    assertEquals("Not accepted", waiting.headline)
    assertEquals("Pending: Waiting for controller", waiting.problem)
  }

  @Test
  fun anHttpRouteTellsWhatEachGatewaySaid() {
    val page =
      GatewayPages.route(
        "HTTPRoute",
        json(
          """{"metadata":{"namespace":"media"},"spec":{"hostnames":["tv.lab"],"parentRefs":[{"name":"main","namespace":"edge","sectionName":"https"},{"name":"internal"}],
          "rules":[{"matches":[{"path":{"value":"/"}}],"backendRefs":[{"name":"jellyfin","port":8096}]}]},
          "status":{"parents":[
          {"parentRef":{"name":"main","namespace":"edge","sectionName":"https"},"conditions":[{"type":"Accepted","status":"True"},{"type":"ResolvedRefs","status":"True"}]},
          {"parentRef":{"name":"internal"},"conditions":[{"type":"Accepted","status":"True"},{"type":"ResolvedRefs","status":"False","reason":"BackendNotFound","message":"service jellyfin not found"}]}]}}"""
        )
      ).en()
    assertEquals("Backends not resolved", page.headline)
    assertEquals("internal: accepted, backends not resolved (BackendNotFound: service jellyfin not found)", page.problem)
    assertEquals(listOf(Stat("1/2", "gateways ok", true)), page.stats)
    assertEquals("main/https: accepted · backends resolved", page.rows.first { it.first == "Gateway" }.second)
    assertEquals(
      listOf("gateway" to Ref("Gateway", "edge", "main", "gateway.networking.k8s.io"), "gateway" to Ref("Gateway", "media", "internal", "gateway.networking.k8s.io")),
      page.links,
    )
    assertEquals(Entry("/", "→ jellyfin:8096", target = Ref("Service", "media", "jellyfin")), page.entries.single())
    // No Gateway was read: the hostname opens on https.
    assertEquals(mapOf("tv.lab" to "https://tv.lab"), page.urls)
  }

  @Test
  fun aRouteTwoGatewaysRefuseKeepsTheReasonItsCardDoesNotSay() {
    fun parent(name: String, reason: String) = """{"parentRef":{"name":"$name"},"conditions":[{"type":"Accepted","status":"False","reason":"$reason"}]}"""
    fun gateways(second: String) =
      GatewayPages.route(
        "HTTPRoute",
        json("""{"metadata":{"namespace":"media"},"spec":{"parentRefs":[{"name":"main"},{"name":"internal"}]},"status":{"parents":[${parent("main", "NotAllowedByListeners")},${parent("internal", second)}]}}"""),
      ).en()
    val page = gateways("NoMatchingListenerHostname")
    assertEquals("main: not accepted (NotAllowedByListeners)", page.problem)
    assertEquals(listOf("main: not accepted", "internal: not accepted (NoMatchingListenerHostname)"), page.rows.filter { it.first == "Gateway" }.map { it.second })
    assertEquals(listOf("main: not accepted", "internal: not accepted"), gateways("NotAllowedByListeners").rows.filter { it.first == "Gateway" }.map { it.second })
  }

  @Test
  fun anHttpRouteHostnameOpensOnTheSchemeOfItsListener() {
    val gateway =
      json(
        """{"metadata":{"namespace":"edge","name":"main"},"spec":{"listeners":[
        {"name":"http","port":80,"protocol":"HTTP"},
        {"name":"https","port":443,"protocol":"HTTPS","hostname":"*.lab.example.com"},
        {"name":"admin","port":8443,"protocol":"HTTPS","hostname":"admin.lab.example.com"},
        {"name":"tcp","port":5432,"protocol":"TCP"}]}}"""
      )
    fun route(parent: String) =
      GatewayPages.route(
        "HTTPRoute",
        json("""{"metadata":{"namespace":"media"},"spec":{"hostnames":["tv.lab.example.com","admin.lab.example.com","*.lab.example.com","tv.example.org"],"parentRefs":[$parent]}}"""),
        listOf(gateway),
      ).en()
    val any = route("""{"name":"main","namespace":"edge"}""")
    assertEquals(listOf("Hostname" to "tv.lab.example.com", "Hostname" to "admin.lab.example.com", "Hostname" to "*.lab.example.com", "Hostname" to "tv.example.org"), any.rows)
    assertEquals(
      mapOf("tv.lab.example.com" to "https://tv.lab.example.com", "admin.lab.example.com" to "https://admin.lab.example.com", "tv.example.org" to "http://tv.example.org"),
      any.urls,
    )
    assertEquals("http://tv.lab.example.com", route("""{"name":"main","namespace":"edge","sectionName":"http"}""").urls["tv.lab.example.com"])
    assertEquals("https://admin.lab.example.com:8443", route("""{"name":"main","namespace":"edge","port":8443}""").urls["admin.lab.example.com"])
    // A Gateway of the route's own namespace is another one: nothing is known of the parent.
    assertEquals("https://tv.example.org", route("""{"name":"main"}""").urls["tv.example.org"])
  }

  @Test
  fun aRuleSaysAllItMatchesAndWhatItDoesWithItsRequests() {
    fun page(rules: String) = GatewayPages.route("HTTPRoute", json("""{"metadata":{"namespace":"media"},"spec":{"rules":[$rules]}}""")).en().entries
    fun rule(match: String, more: String = "") = """{"matches":[$match],"backendRefs":[{"name":"web","port":80}]$more}"""
    val titles =
      page(
        listOf(
          rule("""{"path":{"type":"PathPrefix","value":"/"},"headers":[{"name":"x-canary","value":"1"}]}"""),
          rule("""{"method":"GET","path":{"type":"Exact","value":"/health"}}"""),
          rule("""{"path":{"type":"RegularExpression","value":"/v[12]/.*"},"queryParams":[{"type":"RegularExpression","name":"beta","value":"y.*"}]},{"path":{"value":"/b"}}"""),
          rule("""{"path":{"value":"/"}}"""),
        ).joinToString(",")
      )
    assertEquals(listOf("/ x-canary=1", "GET /health (exact)", "/v[12]/.* (regex) ?beta~y.*, /b", "/"), titles.map { it.title })
    assertEquals(listOf("→ web:80"), titles.map { it.detail }.distinct())
    fun does(more: String) = page(rule("""{"path":{"value":"/api"}}""", ",$more")).single().detail?.removePrefix("→ web:80")?.removePrefix("\n")
    assertEquals("sent as api.lab/v2…", does(""""filters":[{"type":"URLRewrite","urlRewrite":{"hostname":"api.lab","path":{"type":"ReplacePrefixMatch","replacePrefixMatch":"/v2"}}}]"""))
    assertEquals("copied to shadow:80 · filter Middleware/strip", does(""""filters":[{"type":"RequestMirror","requestMirror":{"backendRef":{"name":"shadow","port":80}}},{"type":"ExtensionRef","extensionRef":{"group":"g","kind":"Middleware","name":"strip"}}]"""))
    assertEquals("let in by authelia:9091", does(""""filters":[{"type":"ExternalAuth","externalAuth":{"protocol":"HTTP","backendRef":{"name":"authelia","port":9091}}}]"""))
    assertEquals("10s at most · 3s each try · 3 retries on 502, 503", does(""""timeouts":{"request":"10s","backendRequest":"3s"},"retry":{"attempts":3,"codes":[502,503]}"""))
    assertEquals("no time limit · 1 retry", does(""""timeouts":{"request":"0s","backendRequest":"0s"},"retry":{"attempts":1}"""))
    assertEquals("retries on 503", does(""""retry":{"codes":[503]}"""))
    assertEquals("", does(""""filters":[{"type":"RequestHeaderModifier","requestHeaderModifier":{"set":[{"name":"x-env","value":"lab"}]}}],"retry":{}"""))
    // Said once, on the first of the backends the rule shares its requests between.
    val shared = page("""{"timeouts":{"request":"5s"},"backendRefs":[{"name":"a","port":80,"weight":9},{"name":"b","port":80,"weight":1}]}""")
    assertEquals(listOf("→ a:80 · weight 9\n5s at most", "→ b:80 · weight 1"), shared.map { it.detail })
  }

  @Test
  fun whatMayLetARequestInIsNotWrittenInATitle() {
    fun title(name: String, more: String = "") = GatewayPages.route("HTTPRoute", json("""{"metadata":{"namespace":"media"},"spec":{"rules":[{"matches":[{"path":{"value":"/"},"headers":[{"name":"$name","value":"s3cret"$more}],"queryParams":[{"name":"$name","value":"s3cret"}]}]}]}}""")).en().entries.single().title
    for (name in listOf("X-Origin-Verify", "authorization", "api-key", "key", "X-AccessKey", "X-Edge-Token")) assertEquals("/ $name=… ?$name=…", title(name))
    assertEquals("/ cookie~… ?cookie=…", title("cookie", ""","type":"RegularExpression""""))
    for (name in listOf("x-keyboard", "env")) assertEquals("/ $name=s3cret ?$name=s3cret", title(name))
  }

  @Test
  fun aRouteThatSendsNowhereSaysSo() {
    for ((kind, rules) in listOf("GRPCRoute" to "[]", "TCPRoute" to "[{}]")) {
      val page = GatewayPages.route(kind, json("""{"metadata":{"namespace":"media"},"spec":{"rules":$rules}}""")).en()
      assertTrue(kind, page.entries.isEmpty() && page.stats.isEmpty())
      assertEquals(kind, "No rule sends to a Service", page.empty)
    }
  }

  @Test
  fun aRuleWithoutBackendsSaysWhatItDoes() {
    fun page(rules: String) = GatewayPages.route("HTTPRoute", json("""{"metadata":{"namespace":"media"},"spec":{"rules":[$rules]}}""")).en()
    val redirect = """{"filters":[{"type":"RequestRedirect","requestRedirect":{"scheme":"https","statusCode":301}}]}"""
    val only = page(redirect)
    assertEquals(Entry("/", "Redirects to https, 301"), only.entries.single())
    val mixed = page("""$redirect,{"matches":[{"path":{"value":"/old"}}],"filters":[{"type":"RequestRedirect","requestRedirect":{"hostname":"new.lab","port":8443,"path":{"type":"ReplaceFullPath","replaceFullPath":"/x"}}}]},{"backendRefs":[{"name":"web","port":80}]},{"matches":[{"path":{"value":"/none"}}]},{"filters":[{"type":"ExtensionRef","extensionRef":{"group":"g","kind":"HTTPRouteFilter","name":"teapot"}}]}""")
    assertEquals(listOf("Redirects to https, 301", "Redirects to new.lab:8443/x, 302", "→ web:80", "No backend: answers 500", "No backend · filter HTTPRouteFilter/teapot"), mixed.entries.map { it.detail })
    assertEquals(listOf(false, false, false, true, false), mixed.entries.map { it.look })
    assertTrue("the rules are listed", mixed.stats.isEmpty())
  }

  @Test
  fun aParentThatNeverAnsweredIsNamed() {
    fun page(status: String) =
      GatewayPages.route("HTTPRoute", json("""{"metadata":{"namespace":"media"},"spec":{"parentRefs":[{"name":"internal"},{"name":"publlic"}]},"status":{"parents":[$status]}}""")).en()
    fun said(name: String, ok: Boolean, more: String = "") = """{"parentRef":{"name":"$name"$more},"conditions":[{"type":"Accepted","status":"${if (ok) "True" else "False"}"}]}"""
    val one = page(said("internal", true))
    assertEquals("Accepted in part", one.headline)
    assertEquals("publlic has not answered", one.problem)
    assertEquals(listOf(Stat("1/2", "gateways ok", true)), one.stats)
    // Two controllers on the same parent, and one the route names no more.
    val two = page(listOf(said("internal", true), said("internal", false), said("gone", true)).joinToString(","))
    assertEquals("Not accepted", two.headline)
    assertEquals(listOf(Stat("0/2", "gateways ok", true)), two.stats)
    val all = page(listOf(said("internal", true, ""","namespace":"media""""), said("publlic", true, ""","sectionName":"http"""")).joinToString(","))
    assertEquals("Accepted", all.headline)
    assertEquals(null, all.problem)
  }

  @Test
  fun anHttpRouteNoGatewayReportedOn() {
    val page = GatewayPages.route("HTTPRoute", json("""{"metadata":{"namespace":"media"},"spec":{"parentRefs":[{"name":"gone"}]}}""")).en()
    assertEquals("No gateway", page.headline)
    assertTrue("the headline says it of the only one", page.stats.isEmpty())
    assertTrue(page.problem!!.startsWith("No gateway reported"))
  }
}
