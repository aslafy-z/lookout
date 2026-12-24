package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The quota that keeps a workload short, on the page of that workload. */
class QuotaRefusalTest {
  private val server = FakeServer()
  private val client = KubeClient(server.url("").toString().trimEnd('/'), server.client)

  private val small = QuotaRefusal("small", setOf("pods"))

  @Test
  fun theCauseNamesTheQuotaAndTheCapsThatRefuse() {
    assertEquals(small, QuotaRefusal.of("exceeded quota: small, requested: pods=1, used: pods=2, limited: pods=2"))
    assertEquals(
      QuotaRefusal("team.compute", setOf("limits.memory", "requests.nvidia.com/gpu")),
      QuotaRefusal.of("exceeded quota: team.compute, requested: limits.memory=2Gi,requests.nvidia.com/gpu=1, used: limits.memory=15Gi,requests.nvidia.com/gpu=4, limited: limits.memory=16Gi,requests.nvidia.com/gpu=4"),
    )
    assertEquals(
      QuotaRefusal("disks", setOf("requests.storage")),
      QuotaRefusal.of("data-db-0: exceeded quota: disks, requested: requests.storage=10Gi, used: requests.storage=95Gi, limited: requests.storage=100Gi"),
    )
  }

  @Test
  fun anotherCauseNamesNone() {
    assertNull(QuotaRefusal.of("admission webhook \"deny.example.com\" denied the request: no"))
    assertNull(QuotaRefusal.of("maximum memory usage per Container is 1Gi, but limit is 2Gi"))
    // The quota has room: the pods do not say what they ask for.
    assertNull(QuotaRefusal.of("failed quota: small: must specify limits.cpu for: web"))
  }

  /** The quota small of two caps, and two pods of web beside one of api; a path in [refused] may not be read. */
  private fun serve(vararg refused: String) {
    server.dispatcher = { r ->
      when (val path = r.url.encodedPath.substringAfter("/api/v1/namespaces/shop/")) {
        in refused -> MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"$path is forbidden: User \"jo\" cannot get resource \"$path\" in the namespace \"shop\""}""")
        "resourcequotas/small" ->
          MockResponse(body = """{"metadata":{"name":"small"},"spec":{"hard":{"pods":"3","services":"5"}},"status":{"hard":{"pods":"3","services":"5"},"used":{"pods":"3","services":"1"}}}""")
        "pods" -> MockResponse(body = """{"items":[${listOf(pod("web-0", "web"), pod("web-1", "web"), pod("api-0", "api")).joinToString(",")}]}""")
        else -> MockResponse(code = 404, body = "{}")
      }
    }
  }

  private fun pod(name: String, of: String) =
    """{"metadata":{"name":"$name","namespace":"shop","ownerReferences":[{"kind":"StatefulSet","name":"$of","controller":true}]},"spec":{"containers":[{"name":"main"}]},"status":{"phase":"Running"}}"""

  @Test
  fun onlyTheCapsThatRefuseAreToldWithWhoFillsThem() = runTest {
    serve()
    val use = QuotaRefusal.uses(client, "shop", small).single()
    assertEquals(listOf("small", "pods", "3", "3"), listOf(use.quota, use.resource, use.used, use.hard))
    assertEquals(listOf("web" to 2, "api" to 1), use.shares.map { it.workload.name to it.pods })
  }

  @Test
  fun aQuotaIsToldWithoutThePodsThatMayNotBeListed() = runTest {
    serve("pods")
    assertEquals(listOf("pods" to emptyList<QuotaShare>()), QuotaRefusal.uses(client, "shop", small).map { it.resource to it.shares })
  }

  @Test
  fun aQuotaThatMayNotBeReadOrIsGoneIsNotTold() = runTest {
    serve("resourcequotas/small")
    assertEquals(emptyList<QuotaUse>(), QuotaRefusal.uses(client, "shop", small))
    serve()
    assertEquals(emptyList<QuotaUse>(), QuotaRefusal.uses(client, "shop", QuotaRefusal("gone", setOf("pods"))))
  }
}
