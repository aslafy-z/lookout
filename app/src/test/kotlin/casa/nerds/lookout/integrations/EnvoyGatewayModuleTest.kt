package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.GatewayPages.Obj
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnvoyGatewayModuleTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")
  private val longAgo = "2026-12-01T00:00:00Z"
  private val justNow = "2026-12-24T11:58:00Z"

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun condition(type: String, status: String, reason: String = type, message: String = "", since: String = longAgo) =
    """{"type":"$type","status":"$status","reason":"$reason","message":"$message","lastTransitionTime":"$since"}"""

  private val accepted = condition("Accepted", "True")

  /** The policy [name] of [namespace] on [target], a kind and a name with the part it is for, asking for [spec]; the Gateway edge/main has [said], null when it has not answered. */
  private fun policy(kind: String, name: String, target: String, spec: String, said: List<String>? = listOf(accepted), namespace: String = "web", created: String = longAgo): Obj {
    val (of, called) = target.split("/")
    val part = target.split("/").getOrNull(2)?.let { ""","sectionName":"$it"""" }.orEmpty()
    val ancestors = said?.let { """{"ancestorRef":{"kind":"Gateway","namespace":"edge","name":"main","sectionName":"https"},"conditions":[${it.joinToString()}]}""" }.orEmpty()
    return Obj(
      kind,
      json(
        """{"metadata":{"namespace":"$namespace","name":"$name","creationTimestamp":"$created"},
        "spec":{"targetRefs":[{"group":"gateway.networking.k8s.io","kind":"$of","name":"$called"$part}],$spec},"status":{"ancestors":[$ancestors]}}"""
      ),
    )
  }

  private val key = """"apiKeyAuth":{"credentialRefs":[{"name":"keys"}]}"""
  private val limit = """"connection":{"bufferLimit":"32Mi"}"""

  private val route = json("""{"metadata":{"namespace":"web","name":"shop","labels":{"tier":"public"}},"spec":{"parentRefs":[{"namespace":"edge","name":"main","sectionName":"https"}]}}""")

  private fun told(e: Entry) = Triple(e.title, e.detail?.en(), e.ok)

  @Test
  fun aRouteListsWhatItsPoliciesAskFor() {
    val timeout = policy("BackendTrafficPolicy", "slow", "HTTPRoute/shop", """"timeout":{"http":{"requestTimeout":"0s"}},"retry":{"numRetries":2}""")
    val other = policy("SecurityPolicy", "blog", "HTTPRoute/blog", key)
    val elsewhere = policy("SecurityPolicy", "twin", "HTTPRoute/shop", key, namespace = "home")
    val rows = EnvoyPolicies.ofRoute("HTTPRoute", route, listOf(policy("SecurityPolicy", "shop", "HTTPRoute/shop", key), timeout, other, elsewhere))
    assertEquals(listOf(Triple("shop", "SecurityPolicy · API key", true), Triple("slow", "BackendTrafficPolicy · no request timeout, retry", true)), rows.map(::told))
    assertEquals(Ref("SecurityPolicy", "web", "shop", EnvoyPolicies.GROUP), rows.first().target)
  }

  /** What the Gateway asks of every route applies too, unless the route has a policy of the same kind that is not merged with it. */
  @Test
  fun aRouteSaysWhichPolicyOfItsGatewayItsOwnReplaces() {
    fun above(vararg said: String) = policy("BackendTrafficPolicy", "edge", "Gateway/main", limit, listOf(accepted) + said, namespace = "edge")
    val replaced = condition("Overridden", "True", message = "This policy is being overridden by other backendTrafficPolicies for these routes: [home/shop web/shop]")
    fun row(policy: Obj) = told(EnvoyPolicies.ofRoute("HTTPRoute", route, listOf(policy)).single())
    val facts = "BackendTrafficPolicy · connection · from Gateway main"
    assertEquals(Triple("edge", facts, true), row(above()))
    assertEquals(Triple("edge", "$facts\nNot applied: this route has its own", null), row(above(replaced)))
    assertEquals("one of the same name elsewhere", Triple("edge", facts, true), row(above(replaced.replace(" web/shop", ""))))
  }

  @Test
  fun aPolicyOnAnotherListenerIsNotThatOfTheRoute() {
    val http = policy("SecurityPolicy", "plain", "Gateway/main/http", key, namespace = "edge")
    val https = policy("SecurityPolicy", "closed", "Gateway/main/https", key, namespace = "edge")
    assertEquals(listOf("closed"), EnvoyPolicies.ofRoute("HTTPRoute", route, listOf(http, https)).map { it.title })
  }

  @Test
  fun aPolicyPicksItsRoutesByTheirLabels() {
    fun picking(tier: String) =
      Obj("SecurityPolicy", json("""{"metadata":{"namespace":"web","name":"$tier"},"spec":{"targetSelectors":[{"group":"gateway.networking.k8s.io","kind":"HTTPRoute","matchLabels":{"tier":"$tier"}}],$key}}"""))
    assertEquals(listOf(Triple("public", "SecurityPolicy · API key · no status", null)), EnvoyPolicies.ofRoute("HTTPRoute", route, listOf(picking("public"), picking("private"))).map(::told))
  }

  @Test
  fun aRefusedPolicySaysWhyOnTheRoute() {
    val refused = policy("SecurityPolicy", "shop", "HTTPRoute/shop", key, listOf(condition("Accepted", "False", "Invalid", "secret web/keys does not exist")))
    assertEquals(Triple("shop", "SecurityPolicy · API key\nmain/https: Invalid: secret web/keys does not exist", false), told(EnvoyPolicies.ofRoute("HTTPRoute", route, listOf(refused)).single()))
  }

  @Test
  fun aPolicyForOneListenerDoesNotCoverARouteOnTheWholeGateway() {
    val https = policy("BackendTrafficPolicy", "slow", "Gateway/main/https", limit, namespace = "edge")
    fun on(vararg listeners: String?) =
      json("""{"metadata":{"namespace":"web","name":"open"},"spec":{"parentRefs":[${listeners.joinToString(",") { l -> """{"name":"main","namespace":"edge"${l?.let { ""","sectionName":"$it"""" }.orEmpty()}}""" }}]}}""")
    fun row(route: JsonObject) = EnvoyPolicies.ofRoute("HTTPRoute", route, listOf(https)).map { told(it).second }
    assertEquals(listOf("BackendTrafficPolicy · connection · from Gateway main · only https"), row(on(null)))
    assertEquals(listOf("BackendTrafficPolicy · connection · from Gateway main"), row(on("https")))
    assertEquals(listOf("BackendTrafficPolicy · connection · from Gateway main · only https"), row(on("http", "https")))
    assertEquals(emptyList<String>(), row(on("http")))
  }

  @Test
  fun aGatewayCountsTheRoutesThatHaveTheirOwn() {
    val gateway = json("""{"metadata":{"namespace":"edge","name":"main"}}""")
    val replaced = condition("Overridden", "True", message = "This policy is being overridden by other backendTrafficPolicies for these routes: [web/blog web/shop]")
    val policies =
      listOf(
        policy("BackendTrafficPolicy", "edge", "Gateway/main", limit, listOf(accepted, replaced), namespace = "edge"),
        policy("ClientTrafficPolicy", "clients", "Gateway/main/https", """"http3":{}""", namespace = "edge"),
        policy("ClientTrafficPolicy", "other", "Gateway/inside", """"http3":{}""", namespace = "edge"),
      )
    assertEquals(
      listOf(Triple("edge", "BackendTrafficPolicy · connection\nNot applied to 2 routes that have their own", true), Triple("clients", "ClientTrafficPolicy · http3 · only https", true)),
      EnvoyPolicies.ofGateway(gateway, policies).map(::told),
    )
  }

  @Test
  fun thePageOfAPolicySaysWhereItAppliesAndWhereNot() {
    val replaced = condition("Overridden", "True", message = "This policy is being overridden by other backendTrafficPolicies for these listeners: [https] and these routes: [web/blog web/shop]")
    val page = EnvoyPolicies.page("BackendTrafficPolicy", policy("BackendTrafficPolicy", "edge", "Gateway/main", limit, listOf(accepted, replaced), namespace = "edge").json)
    assertEquals("Accepted", page.headline?.en())
    assertNull(page.problem)
    assertEquals(listOf("Gateway" to "main/https: accepted", "Not applied to" to "web/blog, web/shop"), page.rows.map { (label, value) -> label.en() to value.en() })
    assertEquals(listOf("Target" to Ref("Gateway", "edge", "main", GatewayPages.GROUP)), page.links.map { (label, ref) -> label.en() to ref })
    assertTrue("its fields stay listed", page.values.any { it.key == "connection" && "bufferLimit" in it.value.orEmpty() })
    val silent = EnvoyPolicies.page("SecurityPolicy", policy("SecurityPolicy", "typo", "HTTPRoute/shpo", key, said = null).json)
    assertEquals(listOf("No status", "No Gateway has answered: check that what it targets exists and is attached to one."), listOf(silent.headline?.en(), silent.problem?.en()))
    assertEquals(PageHealth.WARN, silent.health)
  }

  @Test
  fun nowTellsThePoliciesThatDoNotApply() {
    fun refusal(reason: String, since: String = longAgo) = listOf(condition("Accepted", "False", reason, "said", since))
    val items =
      EnvoyGatewayModule.problems(
        EnvoyLists(
          listOf(
            policy("SecurityPolicy", "fine", "HTTPRoute/shop", key),
            policy("BackendTrafficPolicy", "limits", "HTTPRoute/shop", limit, refusal("Invalid")),
            policy("SecurityPolicy", "open", "HTTPRoute/shop", key, refusal("Invalid")),
            policy("SecurityPolicy", "second", "HTTPRoute/shop", key, refusal("Conflicted")),
            policy("SecurityPolicy", "young", "HTTPRoute/shop", key, refusal("Invalid", justNow)),
            policy("SecurityPolicy", "typo", "HTTPRoute/shpo", key, said = null),
            policy("SecurityPolicy", "created", "HTTPRoute/shop", key, said = null, created = justNow),
            policy("EnvoyPatchPolicy", "patch", "Gateway/main", """"jsonPatches":[]""", listOf(accepted, condition("Programmed", "False", "ResourceNotFound", "no such listener"))),
          )
        ),
        now,
      )
    assertEquals(
      listOf(
        Triple("SecurityPolicy|web|open|policy", "main/https: Invalid: said", true),
        Triple("BackendTrafficPolicy|web|limits|policy", "main/https: Invalid: said", false),
        Triple("EnvoyPatchPolicy|web|patch|policy", "main/https: ResourceNotFound: no such listener", false),
        Triple("SecurityPolicy|web|second|policy", "main/https: Conflicted: said", false),
        Triple("SecurityPolicy|web|typo|policy", "No Gateway has answered: check that what it targets exists and is attached to one.", false),
      ),
      items.map { Triple(it.id.key, it.message.en(), it.failing) },
    )
  }

  private val server = FakeServer()
  private val asked = CopyOnWriteArrayList<String>()
  private val served = mutableMapOf<String, List<JsonObject>>()

  init {
    server.dispatcher = { request ->
      val path = request.url.encodedPath
      asked += path
      if ("/namespaces/edge/" in path) MockResponse(code = 403, body = """{"kind":"Status","code":403,"reason":"Forbidden","message":"forbidden"}""")
      else MockResponse(body = JsonObject(mapOf("items" to JsonArray(served[path].orEmpty()))).toString())
    }
  }

  private fun about(kind: String, obj: JsonObject, vararg found: Integration): EntryList? {
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val of = PageObject(GatewayPages.GROUP, kind, "web", "shop", found.toList()) { obj }
    return runBlocking { withTimeout(10_000) { EnvoyGatewayModule.about(of, kube) { group, k -> KnownVersions.of(group, k)?.versions?.first() } } }
  }

  /** A route without its own policy may still ask for a key by that of its Gateway: that it could not be read is told. */
  @Test
  fun aRouteReadsThePoliciesOfItsNamespaceAndOfItsGateways() {
    val envoy = Integration(IntegrationKind.ENVOY_GATEWAY, raw(EnvoyPolicies.GROUP))
    served["/apis/gateway.envoyproxy.io/v1alpha1/namespaces/web/securitypolicies"] = listOf(policy("SecurityPolicy", "shop", "HTTPRoute/shop", key).json)
    val list = about("HTTPRoute", route, envoy)
    assertEquals("Policies", list?.title?.en())
    assertEquals(listOf(Triple("shop", "SecurityPolicy · API key", true), Triple("edge", "Not read: SecurityPolicy, BackendTrafficPolicy, EnvoyExtensionPolicy", null)), list?.entries?.map(::told))
    assertEquals(6, asked.size)
    asked.clear()
    assertNull("not on this cluster", about("HTTPRoute", route))
    assertNull("not a route", about("GatewayClass", route, envoy))
    assertEquals(emptyList<String>(), asked.toList())
  }
}
