package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The page of an EndpointSlice and the rows of a Service's slices. `gateway/endpointslices-web.json`
 * is the slice kind made for the Service web of gwfx-apps: two ready pods, one whose readiness
 * probe fails, and one being deleted while its preStop hook runs.
 */
class EndpointSlicesTest {

  private fun fixture(name: String) = Json.parseToJsonElement(javaClass.getResource("/gateway/$name.json")!!.readText()).jsonObject

  private val list = fixture("endpointslices-web")
  private val slice = (list["items"] as JsonArray)[0].jsonObject
  private val name = (slice["metadata"] as JsonObject)["name"].let { (it as JsonPrimitive).content }

  @Test
  fun aSliceTellsEachEndpointInWords() {
    val page = EndpointSlices.page(slice).en()
    assertEquals("2 of 4 endpoints ready", page.headline)
    assertNull(page.problem)
    assertEquals(listOf(Stat("2/4", "ready", true), Stat("1", "terminating", true)), page.stats)
    assertEquals(listOf("Address type" to "IPv4", "Port http" to "8080/TCP", "Port https" to "8443/TCP", "Managed by" to "endpointslice-controller.k8s.io"), page.rows)
    assertEquals(listOf("svc" to Ref("Service", "gwfx-apps", "web")), page.links)
    val byPod = page.entries.associateBy { it.title }
    assertEquals(EntryEn("web-unready", "10.244.0.5 · not ready", target = Ref("Pod", "gwfx-apps", "web-unready"), facts = listOf("Node" to "lk-gw-control-plane"), look = true), byPod["web-unready"])
    assertEquals("10.244.0.10 · terminating, still serving", byPod["web-leaving"]?.detail)
    // A ready endpoint says nothing of its state.
    val ready = page.entries.filter { it.ok == true }
    assertEquals(2, ready.size)
    assertEquals(listOf(false, false), ready.map { it.look })
    assertEquals(listOf(true, true), ready.map { it.detail?.startsWith("10.244.0.") })
  }

  @Test
  fun missingConditionsAreReadAsTheApiDefinesThemAndHintsAreTold() {
    val page =
      EndpointSlices.page(
        Json.parseToJsonElement(
          """{"metadata":{"namespace":"a","name":"s","labels":{"kubernetes.io/service-name":"svc"}},"addressType":"IPv6","futureField":1,
          "endpoints":[{"addresses":["fd00::1"],"zone":"z1","hints":{"forZones":[{"name":"z1"}],"forNodes":[{"name":"n1"}]},"somethingNew":true}],"ports":[{"port":53,"protocol":"UDP","appProtocol":"dns"}]}"""
        ).jsonObject
      ).en()
    assertEquals("1 of 1 endpoints ready", page.headline)
    assertEquals(EntryEn("fd00::1", null, ok = true, facts = listOf("Zone" to "z1", "Hints" to "zone z1, node n1")), page.entries.single())
    assertEquals("Port" to "53/UDP · dns", page.rows[1])
  }

  @Test
  fun aServiceListsItsSlicesOneRowEach() {
    assertEquals(
      listOf(EntryEn(name, "IPv4 · 2 of 4 endpoints ready", target = Ref("EndpointSlice", "gwfx-apps", name, "discovery.k8s.io"), look = true)),
      EndpointSlices.rows(list).map { it.en() },
    )
    // Its endpoints answer nothing without a port, which only a headless Service may leave out.
    val closed = Json.parseToJsonElement("""{"items":[{"metadata":{"namespace":"a","name":"s"},"addressType":"IPv4","endpoints":[{"addresses":["10.0.0.1"]}],"ports":[]}]}""").jsonObject
    assertEquals("IPv4 · 1 of 1 endpoint ready · no port" to true, EndpointSlices.rows(closed, needPort = true).single().let { it.detail?.en() to it.look })
    assertEquals("IPv4 · 1 of 1 endpoint ready" to false, EndpointSlices.rows(closed).single().let { it.detail?.en() to it.look })
    // The endpoints of the Service read from the same list: the page shows the counts and the ones not ready.
    val endpoints = ObjectFacts.endpoints(list)
    assertEquals(listOf("web-unready", "web-leaving"), endpoints.filter { !it.ready }.map { it.pod })
  }
}
