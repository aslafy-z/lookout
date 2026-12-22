package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HelmReadsTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun kube() = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient())

  /** The lists [read] asks for; what the credentials may read is asked too, and not answered. */
  private fun asked(read: suspend (KubeClient) -> Unit): List<String> {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = if ("labelSelector" in request.target.orEmpty()) MockResponse(body = """{"items":[]}""") else MockResponse(code = 404)
      }
    runBlocking { read(kube()) }
    return List(server.requestCount) { server.takeRequest().target.orEmpty() }.filter { "labelSelector" in it }.also { assertEquals(2, it.size) }
  }

  /** The cache of the API server, which answers version 0, may pass over a limit and send every revision. */
  @Test
  fun lookingForOneReleaseAsksForOneObjectAndNoVersion() {
    val asked = asked { HelmReads.seen(it) }
    assertTrue(asked.toString(), asked.all { "limit=1" in it && "resourceVersion" !in it })
  }

  @Test
  fun theWholeListComesFromTheCache() {
    val asked = asked { HelmReads.releases(it) }
    assertEquals(asked.toString(), true, asked.all { it.endsWith("&resourceVersion=0") && "limit" !in it })
  }
}
