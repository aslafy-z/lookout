package casa.nerds.lookout.integrations

import casa.nerds.lookout.integrations.TraefikPages.GROUP
import casa.nerds.lookout.integrations.TraefikPages.MIDDLEWARE
import casa.nerds.lookout.integrations.TraefikPages.ROUTE
import casa.nerds.lookout.integrations.TraefikPages.SERVICE
import casa.nerds.lookout.integrations.TraefikPages.TCP_ROUTE
import casa.nerds.lookout.integrations.TraefikPages.TLS_OPTION
import casa.nerds.lookout.integrations.TraefikPages.TLS_STORE
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.io.File
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraefikTest {
  private val now = Instant.parse("2026-12-25T00:00:00Z")
  private val samples = Json.parseToJsonElement(File("src/test/resources/traefik/objects.json").readText()).jsonArray.map { it.jsonObject }.associateBy { it.text("kind").orEmpty() }
  private val asked = CopyOnWriteArrayList<String>()

  /** What the cluster serves, by path; the API server has nothing else. */
  private val served = mutableMapOf<String, String>()

  private val kube =
    FakeServer().let { server ->
      server.dispatcher = { request ->
        val path = request.url.encodedPath
        asked += path
        served[path]?.let { MockResponse(body = it) } ?: MockResponse(code = 404, body = """{"kind":"Status","code":404}""")
      }
      KubeClient(server.url("").toString().trimEnd('/'), server.client)
    }

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun of(kind: String, name: String, spec: String, namespace: String = "shop") = json("""{"kind":"$kind","metadata":{"namespace":"$namespace","name":"$name"},"spec":{$spec}}""")

  private fun page(kind: String, obj: JsonObject): KindPage =
    runBlocking { withTimeout(10_000) { TraefikModule.page(PageObject(GROUP, kind, obj.text("metadata", "namespace"), obj.text("metadata", "name").orEmpty()) { obj }, kube) { group, k -> KnownVersions.of(group, k)?.versions?.first() ?: "v1" } } }!!

  /** A Service of the namespace shop on port 80, with one endpoint that answers or not. */
  private fun service(name: String, ready: Boolean = true, spec: String = """"ports":[{"name":"http","port":80}]""") {
    served["/api/v1/namespaces/shop/services/$name"] = """{"metadata":{"namespace":"shop","name":"$name"},"spec":{"selector":{"app":"$name"},$spec}}"""
    served["/apis/discovery.k8s.io/v1/namespaces/shop/endpointslices"] = """{"items":[{"metadata":{"name":"s"},"ports":[{"port":8080}],"endpoints":[{"addresses":["192.0.2.1"],"conditions":{"ready":$ready}}]}]}"""
  }

  private fun serve(kind: String, name: String, spec: String = "", namespace: String = "shop") {
    served["/apis/traefik.io/v1alpha1/namespaces/$namespace/${kind.lowercase()}s/$name"] = of(kind, name, spec, namespace).toString()
  }

  private fun rule(services: String, match: String = "Host(`shop.example.com`)", more: String = "") = """{"match":"$match","services":[$services]$more}"""

  private fun route(vararg rules: String, more: String = "") = of(ROUTE, "shop", """"routes":[${rules.joinToString()}]$more""")

  private fun addresses(rule: String) = TraefikRule.addresses(rule).map { it.host to it.path }

  @Test
  fun aRuleTellsTheAddressesItTakes() {
    assertEquals(listOf("a.example.com" to null), addresses("Host(`a.example.com`)"))
    assertEquals(listOf("a.example.com" to "/cart", "a.example.com" to "/pay"), addresses("Host(`a.example.com`) && (PathPrefix(`/cart`) || Path(\"/pay\"))"))
    assertEquals("the syntax of v2", listOf("a.example.com" to "/x", "b.example.com" to "/x"), addresses("Host(`a.example.com`, `b.example.com`) && PathPrefix(`/x`)"))
    assertEquals("a negation and a header name no address", listOf("a.example.com" to null), addresses("Host(`a.example.com`) && !Path(`/admin`) && Header(`X-Beta`, `1`)"))
    assertEquals(listOf(null to null), addresses("HostRegexp(`.+`)"))
    assertEquals(listOf(null to null), addresses("HostSNI(`*`)"))
    for (broken in listOf("", "Host", "Host(", "Host(`a`", "Host(`a`) &&", "Host(`a`) x", "Host()", "(".repeat(5000), "!".repeat(5000))) assertEquals(broken.take(20), emptyList<Any>(), addresses(broken))
    assertEquals("bounded", 20, addresses((1..50).joinToString(" || ") { "Host(`h$it.example.com`)" }).size)
  }

  @Test
  fun aRouteSaysWhereItSendsAndThroughWhat() {
    service("web")
    serve(MIDDLEWARE, "sign-in", """"basicAuth":{"secret":"users"}""")
    val obj = route(rule("""{"name":"web","port":80}""", "Host(`shop.example.com`) && PathPrefix(`/cart`)", ""","middlewares":[{"name":"sign-in"},{"name":"gzip@file"}]"""), more = ""","entryPoints":["websecure"],"ingressClassName":"traefik"""")
    val page = page(ROUTE, obj)
    assertNull(page.headline?.en())
    assertEquals(mapOf("Class" to "traefik", "Entry points" to "websecure"), page.rows.associate { (label, value) -> label.en() to value.en() })
    val line = page.entries.single()
    assertEquals("Host(`shop.example.com`) && PathPrefix(`/cart`)", line.title)
    assertTrue(line.detail?.en(), line.detail?.en().orEmpty().let { it.startsWith("→ web:80") && it.endsWith("\nthrough sign-in, gzip@file") })
    assertEquals(true, line.ok)
    assertEquals("https://shop.example.com/cart", line.url)
    assertEquals(Ref("Service", "shop", "web"), line.target)
    assertEquals(listOf(Triple("sign-in", "basicAuth", null), Triple("gzip@file", null, null)), page.lists.single().entries.map { Triple(it.title, it.detail?.en(), it.ok) })
    assertTrue("what another provider has is not asked for", asked.none { "gzip" in it })
    assertEquals("http://shop.example.com", page(ROUTE, route(rule("""{"name":"web","port":80}"""))).entries.single().url)
  }

  /** Each takes the whole route away, with nothing said on the object. */
  @Test
  fun aRouteTraefikLeavesOutSaysForWhat() {
    service("web")
    fun said(vararg rules: String, more: String = "") = page(ROUTE, route(*rules, more = more)).let { Triple(it.headline?.en(), it.health, it.problem?.en()) }
    val out = "Traefik leaves such a route out: its requests get a 404 or go to another route."
    val fine = rule("""{"name":"web","port":80}""")
    assertEquals(Triple("gone: Service not found", PageHealth.FAIL, out), said(rule("""{"name":"gone","port":80}""")))
    assertEquals("the other route still serves", Triple("gone: Service not found", PageHealth.WARN, out), said(rule("""{"name":"gone","port":80}"""), fine))
    assertEquals("one Service of the two takes the route away", PageHealth.FAIL, said(rule("""{"name":"web","port":80},{"name":"gone","port":80}""")).second)
    assertEquals(Triple("web: the Service has no port 81", PageHealth.FAIL, out), said(rule("""{"name":"web","port":81}""")))
    assertEquals(Triple("web: port 80 is in quotes: Traefik looks for a port of that name", PageHealth.FAIL, out), said(rule("""{"name":"web","port":"80"}""")))
    assertEquals(Triple("web: no port given", PageHealth.FAIL, out), said(rule("""{"name":"web"}""")))
    assertNull("a port by its name", said(rule("""{"name":"web","port":"http"}""")).first)
    assertEquals(Triple("sign-in: Middleware not found", PageHealth.FAIL, out), said(rule("""{"name":"web","port":80}""", more = ""","middlewares":[{"name":"sign-in"}]""")))
    assertEquals(Triple("split: TraefikService not found", PageHealth.FAIL, out), said(rule("""{"name":"split","kind":"TraefikService"}""")))
    assertEquals(Triple("modern: TLSOption not found", PageHealth.FAIL, out), said(fine, more = ""","tls":{"options":{"name":"modern"}}"""))
    assertEquals(Triple("front: IngressRoute not found", PageHealth.FAIL, out), said(fine, more = ""","parentRefs":[{"name":"front"}]"""))
    assertNull("Traefik's own", said(rule("""{"name":"api@internal","kind":"TraefikService"}""")).first)
  }

  /** Traefik serves the route with a certificate of its own then. */
  @Test
  fun aSecretThatIsMissingIsAMatterOfCertificate() {
    service("web")
    val page = page(ROUTE, route(rule("""{"name":"web","port":80}"""), more = ""","tls":{"secretName":"shop-tls"}"""))
    assertEquals("Certificate of shop.example.com: no Secret shop-tls", page.headline?.en())
    assertNull(page.problem)
    assertEquals(PageHealth.FAIL, page.health)
    assertEquals(true, page.entries.single().ok)
  }

  @Test
  fun overTcpTheOtherServicesOfARuleStillServe() {
    service("db", spec = """"ports":[{"port":5432}]""")
    fun sentTo(services: String) = page(TCP_ROUTE, of(TCP_ROUTE, "db", """"routes":[${rule(services, "HostSNI(`*`)")}]"""))
    val one = sentTo("""{"name":"db","port":5432},{"name":"gone","port":5432}""")
    assertEquals("gone: Service not found" to PageHealth.WARN, one.headline?.en() to one.health)
    assertNull(one.problem)
    val none = sentTo("""{"name":"gone","port":5432}""")
    assertEquals(PageHealth.FAIL to "Traefik leaves such a route out.", none.health to none.problem?.en())
    assertNull("no browser speaks it", one.entries.first().url)
  }

  @Test
  fun aTcpRouteWithoutItsTlsOptionsClosesItsConnections() {
    service("db", spec = """"ports":[{"port":5432}]""")
    fun with(tls: String) = page(TCP_ROUTE, of(TCP_ROUTE, "db", """"routes":[${rule("""{"name":"db","port":5432}""", "HostSNI(`db.example.com`)")}],"tls":{$tls}""")).let { it.headline?.en() to it.problem?.en() }
    assertEquals("modern: TLSOption not found" to "Traefik closes the connections of such a route.", with(""""options":{"name":"modern"}"""))
    assertEquals("the Service reads the TLS then", null to null, with(""""passthrough":true,"options":{"name":"modern"}"""))
  }

  /** Traefik keeps the options called default under that name alone, for the routes that name none: naming them finds nothing. */
  @Test
  fun theDefaultTlsOptionsAreNotNamed() {
    service("web")
    serve(TLS_OPTION, "default")
    val named = page(ROUTE, route(rule("""{"name":"web","port":80}"""), more = ""","tls":{"options":{"name":"default"}}"""))
    assertEquals("default: Traefik does not find these options by name, leave tls.options out" to PageHealth.FAIL, named.headline?.en() to named.health)
    served["/apis/traefik.io/v1alpha1/ingressroutes"] = """{"items":[]}"""
    served["/apis/traefik.io/v1alpha1/ingressroutetcps"] = """{"items":[]}"""
    val options = page(TLS_OPTION, of(TLS_OPTION, "default", """"minVersion":"VersionTLS12""""))
    assertEquals(listOf("minVersion" to "VersionTLS12", "Used by" to "every route that names no TLS options"), options.rows.map { (label, value) -> label.en() to value.en() })
    assertEquals(emptyList<Any>(), options.lists)
    assertEquals("Nothing uses it", page(TLS_OPTION, of(TLS_OPTION, "modern", """"minVersion":"VersionTLS13"""")).lists.single().empty?.en())
  }

  @Test
  fun aServiceOfAnotherNamespaceSaysTheOptionItNeeds() {
    val line = page(ROUTE, route(rule("""{"name":"web","namespace":"apps","port":80}"""))).entries.single()
    assertEquals("→ apps/web:80 · needs allowCrossNamespace · Service not found", line.detail?.en())
    assertEquals(Ref("Service", "apps", "web"), line.target)
    val through = page(ROUTE, route(rule("""{"name":"web","port":80}""", more = ""","middlewares":[{"name":"sign-in","namespace":"apps"}]"""))).lists.single().entries.single()
    assertEquals("apps/sign-in" to "Middleware not found · needs allowCrossNamespace", through.title to through.detail?.en())
  }

  @Test
  fun aMiddlewareSaysWhatItNeedsAndWhatUsesIt() {
    val uses = route(rule("""{"name":"web","port":80}""", more = ""","middlewares":[{"name":"sign-in"}]"""))
    val other = of(ROUTE, "admin", """"routes":[${rule("""{"name":"web","port":80}""", more = ""","middlewares":[{"name":"sign-in","namespace":"shop"}]""")}]""", namespace = "apps")
    served["/apis/traefik.io/v1alpha1/ingressroutes"] = """{"items":[$uses,$other]}"""
    served["/apis/traefik.io/v1alpha1/middlewares"] = """{"items":[${of(MIDDLEWARE, "all", """"chain":{"middlewares":[{"name":"sign-in"}]}""")}]}"""
    val signIn = of(MIDDLEWARE, "sign-in", """"basicAuth":{"secret":"users","realm":"shop"}""")
    val broken = page(MIDDLEWARE, signIn)
    assertEquals(Triple("users: Secret not found", PageHealth.FAIL, "Traefik leaves it out, and every route that uses it."), Triple(broken.headline?.en(), broken.health, broken.problem?.en()))
    assertEquals(listOf("shop" to "IngressRoute · shop", "admin" to "IngressRoute · apps", "all" to "Middleware · shop"), broken.lists.single().entries.map { it.title to it.detail?.en() })
    served["/api/v1/namespaces/shop/secrets/users"] = """{"metadata":{"namespace":"shop","name":"users"}}"""
    val fine = page(MIDDLEWARE, signIn)
    assertNull(fine.headline)
    assertEquals(listOf("basicAuth"), fine.stats.map { it.value.en() })
    assertEquals(listOf("realm" to "shop"), fine.rows.map { (label, value) -> label.en() to value.en() })
    assertEquals(listOf(Ref("Secret", "shop", "users")), fine.links.map { it.second })
    served.clear()
    assertEquals("an unread list is no empty one", emptyList<Any>(), page(MIDDLEWARE, signIn).lists)
  }

  /** A header or an option of a plugin may hold a credential: its name is told, never its value. */
  @Test
  fun aMiddlewareKeepsItsCredentials() {
    val headers = of(MIDDLEWARE, "h", """"headers":{"customRequestHeaders":{"Authorization":"Bearer example","X-Env":"prod"},"stsSeconds":300}""")
    assertEquals(listOf("customRequestHeaders" to "Authorization, X-Env", "stsSeconds" to "300"), page(MIDDLEWARE, headers).rows.map { (label, value) -> label.en() to value.en() })
    val plugin = page(MIDDLEWARE, of(MIDDLEWARE, "p", """"plugin":{"guard":{"apiKey":"example"}}"""))
    assertEquals(listOf("plugin · guard") to emptyList<Any>(), plugin.stats.map { it.value.en() } to plugin.rows)
    val hidden = IntegrationModules.credentials(GROUP, MIDDLEWARE, samples.getValue(MIDDLEWARE)).map { it.drop(1).joinToString(".") }
    assertEquals(listOf("plugin.guard.guardApiKey", "plugin.guard.cache.password", "headers.customRequestHeaders.Authorization"), hidden)
    val set = of(MIDDLEWARE, "h", """"headers":{"customRequestHeaders":{"X-Origin-Verify":"a","X-Env":"b","Cookie":"c","X-AccessKey":"f"},"customResponseHeaders":{"X-Webhook-Signature":"d","Server":""}},"plugin":{"guard":{"authUrl":"https://auth.example","apiKey":"e"}}""")
    assertEquals(listOf("apiKey", "X-Origin-Verify", "Cookie", "X-AccessKey", "X-Webhook-Signature"), IntegrationModules.credentials(GROUP, MIDDLEWARE, set).map { it.last() })
  }

  @Test
  fun aTraefikServiceSaysWhatPartGoesWhere() {
    service("web")
    service("web-next")
    val split = page(SERVICE, of(SERVICE, "split", """"weighted":{"services":[{"name":"web","port":80,"weight":9},{"name":"web-next","port":80}]}"""))
    assertEquals(listOf("web:80", "web-next:80"), split.entries.map { it.title })
    assertEquals(listOf(true, true), split.entries.map { it.detail?.en().orEmpty().startsWith("weight ") })
    assertNull(split.headline)
    val lost = page(SERVICE, of(SERVICE, "copy", """"mirroring":{"name":"web","port":80,"mirrors":[{"name":"gone","port":80,"percent":10}]}"""))
    assertEquals("mirror, 10 % · Service not found", lost.entries.last().detail?.en())
    assertEquals("one that is missing takes the whole away", Triple("gone: Service not found", PageHealth.FAIL, "Traefik leaves it out, and every route that uses it."), Triple(lost.headline?.en(), lost.health, lost.problem?.en()))
  }

  @Test
  fun aServiceIsToldWhatOfTraefikSendsItTraffic() {
    val service = Ref("Service", "shop", "web")
    fun said(kind: String, obj: JsonObject) = TraefikPages.sends(kind, obj, service)?.let { it.detail?.en() to it.url }
    val matched = route(rule("""{"name":"web","port":80}""", "Host(`shop.example.com`) && PathPrefix(`/cart`)"), rule("""{"name":"api","port":80}""", "Host(`api.example.com`)"), more = ""","tls":{}""")
    assertEquals("IngressRoute · shop.example.com/cart" to "https://shop.example.com/cart", said(ROUTE, matched))
    assertEquals("a rule that does not read is told as it is", "IngressRoute · Host(shop)" to null, said(ROUTE, route(rule("""{"name":"web","port":80}""", "Host(shop)"))))
    assertNull(said(ROUTE, route(rule("""{"name":"api","port":80}"""))))
    assertNull("a TraefikService of that name", said(ROUTE, route(rule("""{"name":"web","kind":"TraefikService"}"""))))
    assertEquals("TraefikService · weight 9" to null, said(SERVICE, of(SERVICE, "split", """"weighted":{"services":[{"name":"web","port":80,"weight":9}]}""")))
  }

  @Test
  fun aServiceAsksForTheRoutesOfItsNamespaceWhereTraefikIs() {
    served["/apis/traefik.io/v1alpha1/namespaces/shop/ingressroutes"] = """{"items":[${route(rule("""{"name":"web","port":80}"""))}]}"""
    fun routes(vararg found: Integration) = runBlocking { withTimeout(10_000) { TraefikModule.routes(PageObject("", "Service", "shop", "web", found.toList()) { json("{}") }, kube) { group, k -> KnownVersions.of(group, k)?.versions?.first() } } }
    assertEquals(emptyList<Any>(), routes())
    assertEquals(0, asked.size)
    assertEquals(listOf("shop"), routes(Integration(IntegrationKind.TRAEFIK, raw(GROUP))).map { it.title })
    assertEquals(4, asked.size)
  }

  @Test
  fun aSecretIsToldWhatOfTraefikNeedsIt() {
    fun said(kind: String, obj: JsonObject, secret: String = "web-tls") = TraefikPages.needs(kind, obj, Ref("Secret", "shop", secret))?.detail?.en()
    val secured = route(rule("""{"name":"web","port":80}""", "Host(`shop.example.com`)"), more = ""","tls":{"secretName":"web-tls"}""")
    assertEquals("IngressRoute · shop.example.com", said(ROUTE, secured))
    assertNull(said(ROUTE, secured, "other"))
    val login = of(MIDDLEWARE, "login", """"basicAuth":{"secret":"users"}""")
    assertEquals("Middleware · basicAuth", said(MIDDLEWARE, login, "users"))
    assertNull(said(MIDDLEWARE, login))
    val clients = """"clientAuth":{"secretNames":["office-ca"]}"""
    assertEquals("TLSOption · clientAuth", said(TLS_OPTION, of(TLS_OPTION, "office", clients), "office-ca"))
    assertNull("of another namespace", said(TLS_OPTION, of(TLS_OPTION, "office", clients, namespace = "edge"), "office-ca"))
    val store = of(TLS_STORE, "default", """"defaultCertificate":{"secretName":"web-tls"},"certificates":[{"secretName":"web-tls"},{"secretName":"other"}]""")
    assertEquals("TLSStore · defaultCertificate, certificates", said(TLS_STORE, store))
    assertEquals("TLSStore · certificates", said(TLS_STORE, store, "other"))
    val trusted = """"rootCAs":[{"configMap":"web-tls"},{"secret":"backend-ca"}],"certificatesSecrets":["client"]"""
    assertEquals("ServersTransport · rootCAs", said("ServersTransport", of("ServersTransport", "backend", trusted), "backend-ca"))
    assertEquals("ServersTransport · certificatesSecrets", said("ServersTransport", of("ServersTransport", "backend", trusted), "client"))
    assertNull("a ConfigMap of that name", said("ServersTransport", of("ServersTransport", "backend", trusted)))
    assertEquals("ServersTransportTCP · rootCAsSecrets", said("ServersTransportTCP", of("ServersTransportTCP", "db", """"tls":{"rootCAsSecrets":["backend-ca"]}"""), "backend-ca"))
  }

  @Test
  fun everyKindHasAPage() {
    for ((kind, obj) in samples) assertTrue(kind, TraefikPages.of(kind, obj, now = now) != null)
    val options = TraefikPages.of(TLS_OPTION, samples.getValue(TLS_OPTION), now = now)!!
    assertEquals(mapOf("minVersion" to "VersionTLS13", "sniStrict" to "true", "alpnProtocols" to "h2", "clientAuthType" to "RequireAndVerifyClientCert"), options.rows.associate { (label, value) -> label.en() to value.en() })
    assertEquals(listOf(Ref("Secret", "edge", "office-ca")), options.links.map { it.second })
  }
}
