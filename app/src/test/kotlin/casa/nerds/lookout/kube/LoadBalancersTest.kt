package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadBalancersTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun service(name: String = "web", type: String = "LoadBalancer", made: String = "2026-12-21T12:00:00Z", ingress: String = "", conditions: String = "", meta: String = "") =
    """{"metadata":{"name":"$name","namespace":"shop","creationTimestamp":"$made"$meta},"spec":{"type":"$type"},"status":{"loadBalancer":{"ingress":[$ingress]},"conditions":[$conditions]}}"""

  private fun json(text: String) = KubeClient.json.parseToJsonElement(text) as JsonObject

  @Test
  fun onlyALoadBalancerThatHadTheTimeToGetAnAddressIsStuck() {
    fun stuck(service: String) = LoadBalancers.isStuck(json(service), now)
    assertTrue(stuck(service()))
    assertTrue("nothing answered at all", LoadBalancers.isStuck(json("""{"metadata":{"creationTimestamp":"2026-12-21T12:00:00Z"},"spec":{"type":"LoadBalancer"}}"""), now))
    assertFalse("just made", stuck(service(made = "2026-12-24T11:55:00Z")))
    assertFalse(stuck(service(type = "ClusterIP")))
    assertFalse(stuck(service(ingress = """{"ip":"192.0.2.7"}""")))
    assertFalse(stuck(service(ingress = """{"hostname":"lb.example.com"}""")))
    assertFalse("on its way out", stuck(service(meta = ""","deletionTimestamp":"2026-12-24T11:00:00Z"""")))
    fun asks(at: String) = ""","managedFields":[{"manager":"kubectl","time":"$at","fieldsV1":{"f:spec":{"f:type":{}}}}]"""
    assertFalse("a ClusterIP one until five minutes ago", stuck(service(meta = asks("2026-12-24T11:55:00Z"))))
    assertTrue(stuck(service(meta = asks("2026-12-24T11:00:00Z"))))
    assertFalse("reached on an address of its own", stuck("""{"metadata":{"creationTimestamp":"2026-12-21T12:00:00Z"},"spec":{"type":"LoadBalancer","externalIPs":["192.0.2.9"]}}"""))
  }

  @Test
  fun thePageSaysThatNoAddressIsThereYet() {
    fun external(service: String) = ObjectFacts.service(json(service)).en().filter { it.first == "External" }
    assertEquals(listOf("External" to "none yet"), external(service()))
    assertEquals(listOf("External" to "192.0.2.7"), external(service(ingress = """{"ip":"192.0.2.7"}""")))
    assertEquals(emptyList<Any>(), external(service(type = "NodePort")))
  }

  @Test
  fun itSaysWhyByItsConditionsElseByItsLastWarning() = runBlocking {
    val asked = CopyOnWriteArrayList<String>()
    val refused = """{"type":"example.com/IPAMRequestSatisfied","status":"False","reason":"no_pool","message":"There are no enabled pools"}"""
    var code = 200
    val server = FakeServer()
    server.dispatcher = { request ->
      val path = request.url.encodedPath
      asked += path
      when {
        code != 200 -> MockResponse(code = code, body = """{"kind":"Status","code":$code}""")
        path == "/api/v1/services" -> MockResponse(body = """{"items":[${service("web")},${service("api", conditions = refused)},${service("ok", ingress = """{"ip":"192.0.2.7"}""")}]}""")
        path == "/api/v1/namespaces/shop/events" ->
          MockResponse(body = """{"items":[{"metadata":{"name":"e"},"type":"Warning","reason":"AllocationFailed","message":"no available IPs","involvedObject":{"kind":"Service","namespace":"shop","name":"web","apiVersion":"v1"}}]}""")
        else -> MockResponse(code = 404, body = """{"kind":"Status","code":404,"reason":"NotFound"}""")
      }
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    assertEquals(
      listOf(AttentionItem.NoAddress("shop", "api", "no_pool: There are no enabled pools"), AttentionItem.NoAddress("shop", "web", "AllocationFailed: no available IPs")),
      LoadBalancers.read(kube, now),
    )
    assertEquals("the events of the one that says nothing", 1, asked.count { it.endsWith("/events") })
    code = 400
    assertEquals("a server that does not sort them by type", emptyList<Any>(), LoadBalancers.read(kube, now))
    code = 500
    assertEquals(500, runCatching { LoadBalancers.read(kube, now) }.exceptionOrNull().let { it as? KubeApiException }?.code)
  }
}
