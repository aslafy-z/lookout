package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.GatewayPages.Obj
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayApiModuleTest {
  private val now = Instant.parse("2026-12-08T12:00:00Z")
  private val longAgo = "2026-01-01T00:00:00Z"
  private val justNow = "2026-12-08T11:58:00Z"

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private fun condition(type: String, status: String, reason: String = type, message: String = "", since: String = longAgo) =
    """{"type":"$type","status":"$status","reason":"$reason","message":"$message","lastTransitionTime":"$since"}"""

  private val programmed = listOf(condition("Accepted", "True"), condition("Programmed", "True"))
  private val resolved = listOf(condition("Accepted", "True"), condition("ResolvedRefs", "True"))

  /** The Gateway [name] of the namespace edge with the listeners http, which is well, and [https]. */
  private fun gateway(name: String = "main", said: List<String> = programmed, https: List<String> = programmed, created: String = longAgo, more: String = "") =
    json(
      """{"metadata":{"namespace":"edge","name":"$name","creationTimestamp":"$created"$more},
      "spec":{"gatewayClassName":"envoy","listeners":[{"name":"http","port":80,"protocol":"HTTP"},{"name":"https","port":443,"protocol":"HTTPS"}]},
      "status":{"conditions":[${said.joinToString()}],"listeners":[{"name":"http","conditions":[${programmed.joinToString()}]},{"name":"https","conditions":[${https.joinToString()}]}]}}"""
    )

  /** The route [name] of the namespace web: the Gateways of edge it names ("main", or "main/https" for one listener), each with what it said of it, null for one that has not answered. */
  private fun route(name: String, vararg parents: Pair<String, List<String>?>, kind: String = "HTTPRoute", created: String = longAgo, more: String = ""): Obj {
    fun ref(parent: String) = parent.split("/").let { p -> """{"namespace":"edge","name":"${p[0]}"${if (p.size > 1) ""","sectionName":"${p[1]}"""" else ""}}""" }
    val asked = parents.joinToString { ref(it.first) }
    val said = parents.filter { it.second != null }.joinToString { (parent, conditions) -> """{"parentRef":${ref(parent)},"conditions":[${conditions.orEmpty().joinToString()}]}""" }
    return Obj(kind, json("""{"metadata":{"namespace":"web","name":"$name","creationTimestamp":"$created"$more},"spec":{"parentRefs":[$asked]},"status":{"parents":[$said]}}"""))
  }

  private fun refused(since: String = longAgo) = listOf(condition("Accepted", "False", "NotAllowedByListeners", "namespace not allowed", since), condition("ResolvedRefs", "True"))

  private fun unresolved(since: String = longAgo) = listOf(condition("Accepted", "True"), condition("ResolvedRefs", "False", "BackendNotFound", "service shop not found", since))

  private fun problems(vararg gateways: JsonObject, routes: List<Obj> = emptyList()): List<AttentionItem.OfModule> = GatewayApiModule.problems(GatewayLists(gateways.toList(), routes), now)

  @Test
  fun aGatewayThatIsNotProgrammedIsToldWithWhyItSays() {
    val item = problems(gateway("fine"), gateway("main", listOf(condition("Accepted", "True"), condition("Programmed", "False", "AddressNotAssigned", "no address left")))).single()
    assertEquals("Gateway|edge|main|gateway", item.id.key)
    assertEquals("AddressNotAssigned: no address left", item.message.en())
    assertEquals(true to GatewayWord.GATEWAY, item.failing to item.trouble)
  }

  /** The conditions a Gateway is created with are dated 1970: the time it has waited counts from its creation. */
  @Test
  fun aGatewayNoControllerTookIsToldOnceItHasWaited() {
    val pending = listOf("Accepted", "Programmed").map { condition(it, "Unknown", "Pending", "Waiting for controller", "1970-01-01T00:00:00Z") }
    val items = problems(gateway("old", pending), gateway("young", pending, created = justNow), gateway("silent", emptyList()))
    assertEquals(listOf("old" to "Pending: Waiting for controller", "silent" to "No controller reported on this Gateway: check that its class has one running."), items.map { it.name to it.message.en() })
  }

  @Test
  fun aControllerThatSaysNothingOfProgrammedIsNoTrouble() {
    assertEquals(emptyList<AttentionItem>(), problems(gateway(said = listOf(condition("Accepted", "True")))))
  }

  /** That the listener is not programmed follows from the certificate it lacks, which is what there is to mend. */
  @Test
  fun aListenerWithoutItsCertificateIsTold() {
    val missing = condition("ResolvedRefs", "False", "InvalidCertificateRef", "secret wildcard not found")
    val down = problems(gateway(https = listOf(condition("Accepted", "True"), condition("Programmed", "False", "Invalid"), missing))).single()
    assertEquals("Listener https: ResolvedRefs False · InvalidCertificateRef: secret wildcard not found", down.message.en())
    assertEquals(true to GatewayWord.LISTENER, down.failing to down.trouble)
    val serving = problems(gateway(https = programmed + missing)).single()
    assertEquals("it still serves", false to GatewayWord.LISTENER, serving.failing to serving.trouble)
  }

  @Test
  fun aRouteItsGatewayRefusesIsTold() {
    val item = problems(gateway(), routes = listOf(route("shop", "main/https" to refused()), route("fine", "main" to resolved))).single()
    assertEquals("HTTPRoute|web|shop|gateway", item.id.key)
    assertEquals("main/https: not accepted (NotAllowedByListeners: namespace not allowed)", item.message.en())
    assertEquals(true to GatewayWord.REFUSED, item.failing to item.trouble)
  }

  @Test
  fun aRouteThatStillServesInPartIsAmber() {
    val items = problems(gateway(), routes = listOf(route("half", "main/http" to resolved, "main/https" to refused()), route("grpc", "main" to unresolved(), kind = "GRPCRoute")))
    assertEquals(listOf(Triple("grpc", false, GatewayWord.UNRESOLVED), Triple("half", false, GatewayWord.REFUSED)), items.map { Triple(it.name, it.failing, it.trouble) })
    assertEquals("GRPCRoute" to "main: accepted, backends not resolved (BackendNotFound: service shop not found)", items.first().let { it.kind to it.message.en() })
  }

  @Test
  fun aRouteNoGatewayAnsweredIsToldOnceItHasWaited() {
    val item = problems(routes = listOf(route("lost", "gone" to null), route("young", "gone" to null, created = justNow), route("mesh"))).single()
    assertEquals("lost", item.name)
    assertEquals("No gateway reported on this route: check that the gateways it names exist and allow its namespace.", item.message.en())
    assertTrue(item.failing)
  }

  @Test
  fun whatHasJustChangedOrIsBeingDeletedIsNotTold() {
    val going = ""","deletionTimestamp":"$longAgo""""
    val off = { since: String -> listOf(condition("Accepted", "True"), condition("Programmed", "False", "Pending", since = since)) }
    val gateways = arrayOf(gateway("a", off(justNow)), gateway("b", off(longAgo), more = going), gateway("c", https = off(justNow)))
    assertEquals(emptyList<AttentionItem>(), problems(*gateways, routes = listOf(route("a", "ok" to refused(justNow)), route("b", "ok" to refused(), more = going), route("c", "ok" to unresolved(justNow)))))
  }

  @Test
  fun aGatewayStandsForTheRoutesItHoldsBack() {
    val down = gateway("main", listOf(condition("Accepted", "False", "InvalidParameters")))
    val routes =
      listOf(
        route("silent", "main" to null),
        route("taken", "main" to resolved),
        route("other", "main" to null, "second" to resolved),
        route("broken", "main" to unresolved()),
        route("elsewhere", "second" to refused()),
      )
    val items = problems(down, gateway("second"), routes = routes)
    assertEquals(listOf("main" to 3, "elsewhere" to 0, "broken" to 0), items.map { it.name to it.holds })
    assertEquals(listOf(Subject("HTTPRoute", "web", "silent")), items.first().standsFor)
  }

  @Test
  fun aListenerThatIsDownHoldsTheRoutesThatNameItAlone() {
    val down = gateway(https = listOf(condition("Accepted", "False", "PortUnavailable")))
    val routes = listOf(route("https", "main/https" to refused()), route("both", "main/http" to resolved, "main/https" to resolved), route("any", "main" to resolved))
    val item = problems(down, routes = routes).single()
    assertEquals(GatewayWord.LISTENER to 1, item.trouble to item.holds)
    assertEquals(listOf(Subject("HTTPRoute", "web", "https")), item.standsFor)
  }
}
