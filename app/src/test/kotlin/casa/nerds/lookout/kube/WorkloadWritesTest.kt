package casa.nerds.lookout.kube

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class WorkloadWritesTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun writes() = KubeWrites(server.url("").toString().trimEnd('/'), OkHttpClient())

  @Test
  fun cordonSetsTheFieldAndUncordonRemovesIt() {
    assertEquals("""{"spec":{"unschedulable":true}}""", WorkloadWrites.cordon(true))
    assertEquals("""{"spec":{"unschedulable":null}}""", WorkloadWrites.cordon(false))
  }

  @Test
  fun aNodeOffersCordonOrUncordonByItsState() {
    assertEquals(listOf(WriteAction.Cordon("n1", cordon = true)), WorkloadWrites.actions("", "Node", json("""{"metadata":{"name":"n1"},"spec":{}}""")))
    assertEquals(listOf(WriteAction.Cordon("n1", cordon = false)), WorkloadWrites.actions("", "Node", json("""{"metadata":{"name":"n1"},"spec":{"unschedulable":true}}""")))
  }

  @Test
  fun aKindOfAnotherGroupWithTheSameNameGetsNothing() {
    assertEquals(emptyList<WriteAction>(), WorkloadWrites.actions("example.com", "Node", json("""{"metadata":{"name":"n1"}}""")))
  }

  @Test
  fun cordonPatchesTheNode() = runTest {
    server.enqueue(MockResponse(body = "{}"))
    val sent = writes().apply(WriteAction.Cordon("n1", cordon = true), dryRun = true)
    val r = server.takeRequest()
    assertEquals("PATCH", r.method)
    assertEquals("/api/v1/nodes/n1?fieldManager=lookout&dryRun=All", r.target)
    assertEquals("application/merge-patch+json; charset=utf-8", r.headers["Content-Type"])
    assertEquals("""{"spec":{"unschedulable":true}}""", sent.body)
  }
}
