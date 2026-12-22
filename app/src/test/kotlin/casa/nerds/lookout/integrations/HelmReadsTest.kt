package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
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

  private fun asked(read: suspend (KubeClient) -> Unit): List<String> {
    repeat(2) { server.enqueue(MockResponse(body = """{"items":[]}""")) }
    runBlocking { read(kube()) }
    return List(2) { server.takeRequest().target.orEmpty() }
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
