package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ServicesTest {
  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private fun service(spec: String) = json("""{"spec":$spec}""")

  private fun slices(vararg slices: String) = json("""{"items":[${slices.joinToString(",")}]}""")

  private fun slice(ports: String, vararg ready: Boolean) =
    """{"ports":[$ports],"endpoints":[${ready.mapIndexed { i, r -> """{"addresses":["10.0.${ports.length}.$i"],"conditions":{"ready":$r}}""" }.joinToString(",")}]}"""

  private val pod = KubePod(PodMeta(name = "web-1", namespace = "media"), PodSpec(), PodStatus(phase = "Running"))

  private fun told(service: JsonObject, slices: JsonObject?, pods: List<KubePod>? = listOf(pod)) = Services.state(service, slices, pods).let { Triple(it.headline?.en(), it.problem?.en(), it.health) }

  @Test
  fun aServiceSaysItHasNoEndpointOnlyWhenThatWasRead() {
    val balancer = service("""{"type":"LoadBalancer"}""")
    assertEquals(Triple("LoadBalancer", null, null), told(balancer, null))
    // Endpoints kept by hand: what writes them knows why there is none.
    assertEquals(Triple("No endpoint", null, null), told(balancer, slices()))
    assertEquals(Triple("1 of 2 endpoints ready", null, null), told(balancer, slices(slice("", true, false))))
    assertEquals(Triple("ClusterIP", null, null), told(service("{}"), null))
    // It points to a name: it never has an endpoint of its own.
    assertEquals(Triple("db.example.com", null, null), told(service("""{"type":"ExternalName","externalName":"db.example.com"}"""), slices()))
  }

  private val web = service("""{"selector":{"app":"web","tier":"front"},"ports":[{"name":"http","port":80,"targetPort":"web"},{"name":"metrics","port":9090,"targetPort":"metrics"},{"name":"admin","port":81,"targetPort":8081}]}""")
  private val http = """{"name":"http","port":8080}"""
  private val metrics = """{"name":"metrics","port":9090}"""
  private val admin = """{"name":"admin","port":8081}"""

  @Test
  fun aSelectorThatPicksNoPodIsNamed() {
    val no = "No pod has app=web, tier=front: connections to this Service fail."
    assertEquals(Triple("No endpoint", no, PageHealth.FAIL), told(web, slices(), emptyList()))
    val notReady = "No ready pod behind this Service: connections to it fail."
    assertEquals(Triple("0 of 1 endpoints ready", notReady, PageHealth.FAIL), told(web, slices(slice("$http,$metrics,$admin", false))))
    assertEquals("pods that may not be listed", Triple("No endpoint", notReady, PageHealth.FAIL), told(web, slices(), null))
  }

  @Test
  fun aNamedPortThatNoPodHasIsNamed() {
    assertEquals(Triple("2 of 2 endpoints ready", null, null), told(web, slices(slice("$http,$metrics,$admin", true, true))))
    // The other ports answer: it asks for a look.
    assertEquals(Triple("2 of 2 endpoints ready", "No pod has a port named metrics: connections to port 9090 fail.", PageHealth.WARN), told(web, slices(slice("$http,$admin", true, true))))
    // The only port of a Service has no name, there nor in its slices.
    val single = service("""{"selector":{"app":"web"},"ports":[{"port":80,"targetPort":"web"}]}""")
    assertEquals(Triple("0 of 2 endpoints ready", "No pod has a port named web: connections to port 80 fail.", PageHealth.FAIL), told(single, slices(slice("", true, true))))
    assertEquals(Triple("1 of 1 endpoints ready", null, null), told(single, slices(slice("""{"name":"","port":8080}""", true))))
    // Some pods of a rollout have it: those answer.
    assertEquals(Triple("1 of 3 endpoints ready", null, null), told(single, slices(slice("", true, true), slice("""{"name":"","port":8080}""", true))))
  }

  @Test
  fun aHeadlessServiceMayDeclareNoPort() {
    assertEquals(Triple("1 of 1 endpoints ready", null, null), told(service("""{"clusterIP":"None","selector":{"app":"db"}}"""), slices(slice("", true))))
  }
}
