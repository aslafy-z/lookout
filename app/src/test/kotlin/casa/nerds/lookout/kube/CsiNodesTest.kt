package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test

class CsiNodesTest {
  private fun parsed(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

  private val node =
    parsed(
      """{"metadata":{"name":"worker-1"},"spec":{"drivers":[
        {"name":"block.csi.example.com","nodeID":"i-0a1","topologyKeys":["topology.example.com/zone"],"allocatable":{"count":2}},
        {"name":"files.csi.example.com","nodeID":"worker-1","topologyKeys":null},
        {"name":"local.csi.example.com","nodeID":"worker-1","allocatable":{"count":8}}]}}"""
    )

  private fun attachment(driver: String, node: String = "worker-1", attached: Boolean = true) =
    """{"metadata":{"name":"csi-1"},"spec":{"attacher":"$driver","nodeName":"$node"},"status":{"attached":$attached}}"""

  private val held =
    listOf(
        attachment("block.csi.example.com"),
        attachment("block.csi.example.com"),
        attachment("block.csi.example.com", node = "worker-2"),
        attachment("files.csi.example.com"),
        attachment("local.csi.example.com", attached = false),
      )

  @Test
  fun eachDriverSaysHowManyVolumesItHoldsOfHowMany() {
    val page = CsiNodes.page(node, held.map(::parsed)).en()
    assertEquals("Storage drivers", page.listTitle)
    assertEquals(
      listOf(
        EntryEn("block.csi.example.com", "2 of 2 volumes attached", facts = listOf("Topology" to "topology.example.com/zone"), look = true),
        EntryEn("files.csi.example.com", "1 volume attached"),
        EntryEn("local.csi.example.com", "Up to 8 volumes"),
      ),
      page.entries,
    )
  }

  @Test
  fun withoutTheAttachmentsOnlyTheLimitIsSaid() = runTest {
    assertEquals(listOf("Up to 2 volumes", null, "Up to 8 volumes"), CsiNodes.page(node, null).en().entries.map { it.detail })
    val server = FakeServer()
    val client = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","message":"volumeattachments is forbidden"}"""))
    assertEquals("Up to 2 volumes", CsiNodes.read(client, node).en().entries.first().detail)
    server.enqueue(MockResponse(body = """{"items":[${held.joinToString()}]}"""))
    assertEquals("2 of 2 volumes attached", CsiNodes.read(client, node).en().entries.first().detail)
  }

  @Test
  fun aNodeWithoutADriverSaysSo() {
    assertEquals("No storage driver runs on this node.", CsiNodes.page(parsed("""{"metadata":{"name":"cp-1"},"spec":{"drivers":null}}"""), emptyList()).en().empty)
  }
}
