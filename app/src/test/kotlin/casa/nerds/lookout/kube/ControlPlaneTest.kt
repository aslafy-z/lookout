package casa.nerds.lookout.kube

import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.testing.FakeServer
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class ControlPlaneTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun lease(name: String, renewed: String?, labels: String = "") =
    """{"metadata":{"name":"$name","labels":{$labels}},"spec":{"holderIdentity":"n1_x","leaseDurationSeconds":15${renewed?.let { ""","renewTime":"$it"""" }.orEmpty()}}}"""

  private fun apiServer(renewed: String) = lease("apiserver-abc", renewed, """"apiserver.kubernetes.io/identity":"kube-apiserver"""")

  private fun late(vararg leases: String) = ControlPlane.late(leases.map { KubeClient.json.parseToJsonElement(it) as JsonObject }, now)

  private fun pod(created: String, owner: String?, node: String? = "n1") =
    PodSummary("shop", "web-1", node, "Running", 1, 1, 0, meta = PodMeta(creationTimestamp = created, ownerReferences = listOfNotNull(owner?.let { OwnerReference(it, "o", "u", true) })))

  @Test
  fun aLeaseNobodyRenewsTellsThePartThatStopped() {
    val scheduler = lease(ControlPlane.SCHEDULER, "2026-12-24T11:48:00.745868Z")
    val controllers = lease(ControlPlane.CONTROLLERS, "2026-12-24T11:59:55.734087Z")
    val stopped = AttentionItem.NoControl(ControlPlane.SCHEDULER, "2026-12-24T11:48:00.745868Z")
    assertEquals(listOf(stopped), late(apiServer("2026-12-24T11:59:52.804234Z"), scheduler, controllers))
    assertEquals("by the clock of the device, with none of an API server", listOf(stopped), late(scheduler, controllers))
    assertEquals("the cluster writes nothing any more", emptyList<Any>(), late(apiServer("2026-12-24T11:48:02Z"), scheduler, controllers))
    assertEquals("the clock of the device is ahead", emptyList<Any>(), late(apiServer("2026-12-24T11:48:10Z"), scheduler))
    assertEquals(emptyList<Any>(), late(apiServer("2026-12-24T11:59:52Z"), lease(ControlPlane.SCHEDULER, null)))
    assertEquals(emptyList<Any>(), late())
  }

  @Test
  fun aPartThatWorkedSinceOnlyLeftItsLeaseBehind() {
    val since = Instant.parse("2026-12-24T10:00:00Z")
    fun worked(part: String, vararg pods: PodSummary) = ControlPlane.worked(part, since, pods.toList())
    val later = "2026-12-24T11:00:00Z"
    assertEquals(true, worked(ControlPlane.CONTROLLERS, pod(later, "ReplicaSet", node = null)))
    assertEquals("made before", false, worked(ControlPlane.CONTROLLERS, pod("2026-12-24T09:00:00Z", "ReplicaSet")))
    assertEquals("made by an operator", false, worked(ControlPlane.CONTROLLERS, pod(later, "Cluster")))
    assertEquals(true, worked(ControlPlane.SCHEDULER, pod(later, "Cluster")))
    assertEquals("it waits for a node", false, worked(ControlPlane.SCHEDULER, pod(later, "ReplicaSet", node = null)))
    assertEquals("a static pod, and one put on a node by hand", false, worked(ControlPlane.SCHEDULER, pod(later, "Node"), pod(later, null)))
  }

  @Test
  fun thePodsAreReadOnlyWhenALeaseIsLate() = runBlocking {
    var renewed = "2026-12-24T11:59:50Z"
    var created = "2026-12-24T09:00:00Z"
    var code = 200
    var podReads = 0
    val server = FakeServer()
    server.dispatcher = { request ->
      when {
        code != 200 -> MockResponse(code = code, body = """{"kind":"Status","code":$code}""")
        request.url.encodedPath == "/apis/coordination.k8s.io/v1/namespaces/kube-system/leases" -> MockResponse(body = """{"items":[${apiServer("2026-12-24T11:59:52Z")},${lease(ControlPlane.CONTROLLERS, renewed)}]}""")
        else -> {
          podReads++
          MockResponse(
            body =
              """{"kind":"Table","columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"},{"name":"IP"},{"name":"Node"}],"rows":[{"cells":["web-1","1/1","Running",0,"10.0.0.1","n1"],"object":{"metadata":{"namespace":"shop","name":"web-1","creationTimestamp":"$created","ownerReferences":[{"kind":"ReplicaSet","name":"web","uid":"u","controller":true}]}}}]}"""
          )
        }
      }
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    assertEquals(emptyList<Any>(), ControlPlane.read(kube, now))
    assertEquals(0, podReads)
    renewed = "2026-12-24T11:00:00Z"
    assertEquals(listOf(AttentionItem.NoControl(ControlPlane.CONTROLLERS, "2026-12-24T11:00:00Z")), ControlPlane.read(kube, now))
    created = "2026-12-24T11:30:00Z"
    assertEquals(emptyList<Any>(), ControlPlane.read(kube, now))
    code = 403
    assertEquals(emptyList<Any>(), ControlPlane.read(kube, now))
    code = 500
    assertEquals(500, runCatching { ControlPlane.read(kube, now) }.exceptionOrNull().let { it as? KubeApiException }?.code)
  }

  @Test
  fun itComesFirst() {
    val stopped = AttentionItem.NoControl(ControlPlane.CONTROLLERS, "2026-12-24T11:00:00Z")
    val dns = AttentionItem.NoDns("2026-12-24T11:40:00Z")
    val job = AttentionItem.FailedJob("shop", "migrate", "2026-12-24T11:45:00Z")
    assertEquals(listOf(stopped, dns, job), Attention.listed(listOf(job), listOf(dns, stopped)))
    assertEquals(ObjectKey("Lease", "kube-system", "kube-controller-manager", "coordination.k8s.io"), stopped.target(null))
  }
}
