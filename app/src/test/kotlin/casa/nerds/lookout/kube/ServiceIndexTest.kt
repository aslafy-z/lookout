package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceIndexTest {
  private val server = FakeServer()

  private fun row(name: String, type: String, cluster: String, external: String) =
    """{"cells":["$name","$type","$cluster","$external","80/TCP","3d","app=$name"],"object":{"kind":"PartialObjectMetadata","metadata":{"name":"$name","namespace":"shop","uid":"u-$name","labels":{"app":"$name"}}}}"""

  @Test
  fun aServiceIsIndexedWithTheAddressesOfItsLine() = runTest {
    val rows =
      listOf(
        row("web", "LoadBalancer", "10.96.0.12", "192.0.2.10,192.0.2.11"),
        row("api", "LoadBalancer", "10.96.0.13", "<pending>"),
        row("db", "ClusterIP", "None", "<none>"),
        row("mail", "ExternalName", "<none>", "smtp.example.com"),
        row("six", "ClusterIP", "fd00:96::a", "<none>"),
      )
    server.enqueue(
      MockResponse(
        body =
          """{"kind":"Table","columnDefinitions":[{"name":"Name"},{"name":"Type"},{"name":"Cluster-IP"},{"name":"External-IP"},{"name":"Port(s)"},{"name":"Age"},{"name":"Selector"}],"rows":[${rows.joinToString(",")}]}"""
      )
    )
    val read = KubeClient(server.url("").toString().trimEnd('/'), server.client).listMetadata(ResourceTypes.forKind("Service")!!)
    assertEquals("/api/v1/services?includeObject=Metadata&resourceVersion=0", server.takeRequest().target)
    assertEquals(IndexedObject("Service", "shop", "web", mapOf("app" to "web"), addresses = listOf("10.96.0.12", "192.0.2.10", "192.0.2.11"), uid = "u-web"), read.first())
    assertEquals(listOf(listOf("10.96.0.13"), emptyList(), emptyList(), listOf("fd00:96::a")), read.drop(1).map { it.addresses })
  }

  @Test
  fun aServerWithoutTablesTellsThemInTheObjects() {
    val web = """{"metadata":{"name":"web","namespace":"shop"},"spec":{"clusterIP":"10.96.0.12","clusterIPs":["10.96.0.12","fd00:96::a"]},"status":{"loadBalancer":{"ingress":[{"ip":"192.0.2.10"},{"hostname":"lb.example.com"}]}}}"""
    val db = """{"metadata":{"name":"db","namespace":"shop"},"spec":{"clusterIP":"None","clusterIPs":["None"]},"status":{"loadBalancer":{}}}"""
    assertEquals(listOf(listOf("10.96.0.12", "fd00:96::a", "192.0.2.10"), emptyList()), ServiceIndex.parse("""{"kind":"ServiceList","items":[$web,$db]}""").map { it.addresses })
    assertEquals(emptyList<IndexedObject>(), ServiceIndex.parse("""{"kind":"Table","columnDefinitions":[],"rows":null}"""))
  }
}
