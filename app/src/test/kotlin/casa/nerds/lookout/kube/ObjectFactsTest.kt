package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectFactsTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  @Test
  fun readsAService() {
    val svc =
      json(
        """{"spec":{"type":"LoadBalancer","clusterIP":"10.96.0.10","ports":[{"name":"dns","port":53,"targetPort":5353,"protocol":"UDP","nodePort":30053}],
        "selector":{"app":"coredns"}},"status":{"loadBalancer":{"ingress":[{"ip":"192.168.22.200"}]}}}"""
      )
    assertEquals(
      listOf("Type" to "LoadBalancer", "Cluster IP" to "10.96.0.10", "External" to "192.168.22.200", "Port dns" to "53 → 5353/UDP · node 30053", "Selector" to "app=coredns"),
      ObjectFacts.service(svc).en(),
    )
  }

  @Test
  fun readsEndpointSlices() {
    val slices =
      json(
        """{"items":[{"endpoints":[{"addresses":["10.244.1.5"],"conditions":{"ready":true},"targetRef":{"kind":"Pod","name":"coredns-1"}},
        {"addresses":["10.244.2.7"],"conditions":{"ready":false},"targetRef":{"kind":"Pod","name":"coredns-2"}}]}]}"""
      )
    assertEquals(listOf(Endpoint("10.244.1.5", true, "coredns-1"), Endpoint("10.244.2.7", false, "coredns-2")), ObjectFacts.endpoints(slices))
  }

  @Test
  fun readsWhatEveryKindHas() {
    val obj =
      json(
        """{"metadata":{"creationTimestamp":"2026-12-01T10:00:00Z","ownerReferences":[{"kind":"Deployment","name":"web"}],
        "annotations":{"kubectl.kubernetes.io/last-applied-configuration":"{}","team":"infra"}},
        "status":{"conditions":[{"type":"Ready","status":"False","reason":"Pending"},{"type":"DiskPressure","status":"False"}]}}"""
      )
    val facts = ObjectFacts.general(obj, Instant.parse("2026-12-04T10:00:00Z")).en()
    assertTrue(facts.first().second.startsWith("3 d ago"))
    assertEquals("Owner" to "Deployment/web", facts[1])
    assertEquals(mapOf("team" to "infra"), ObjectFacts.annotations(obj))
    val (ready, disk) = ObjectFacts.conditions(obj)
    assertEquals(false, ready.healthy)
    assertEquals(true, disk.healthy)
  }

  @Test
  fun problemConditionsAreGoodWhenFalse() {
    val node = json("""{"status":{"conditions":[{"type":"KernelDeadlock","status":"False"},{"type":"TalosKubeletProblem","status":"False"},{"type":"Ready","status":"True"},{"type":"ReadonlyFilesystem","status":"True"}]}}""")
    assertEquals(listOf(true, true, true, false), ObjectFacts.conditions(node).map { it.healthy })
  }
}
