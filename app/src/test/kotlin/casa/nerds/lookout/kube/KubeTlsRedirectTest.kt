package casa.nerds.lookout.kube

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

/** A Service behind the API server's proxy does not send a call to another path of the API server. */
class KubeTlsRedirectTest {

  private val server = MockWebServer()
  private val proxy = "/api/v1/namespaces/shop/services/alertmanager:9093/proxy"

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun http() = server.url("/").toString().removeSuffix("/").let { it to KubeTls.client(ResolvedContext("c", it, caPem = null, insecureSkipTlsVerify = false, namespace = null, auth = Auth.Token("t"))) }

  private fun redirects(code: Int, call: suspend (String, okhttp3.OkHttpClient) -> Unit) {
    server.enqueue(MockResponse.Builder().code(code).addHeader("Location", "../../../../../../../../api/v1/namespaces/other").build())
    server.enqueue(MockResponse(body = "{}"))
    val before = server.requestCount
    val (url, client) = http()
    val failure = assertThrows(KubeApiException::class.java) { runBlocking { call(url, client) } }
    assertEquals(code, failure.code)
    assertEquals(1, server.requestCount - before)
  }

  @Test
  fun aReadStaysOnItsPath() {
    for (code in listOf(301, 302, 307, 308)) {
      redirects(code) { url, http -> KubeClient(url, http).raw("$proxy/api/v2/alerts") }
      // The answer left for a second call that never came.
      http().let { (url, client) -> runBlocking { KubeClient(url, client).raw("/drain") } }
    }
  }

  @Test
  fun aDeletionStaysOnItsPath() = redirects(307) { url, http -> KubeWrites(url, http).toService(Sent("DELETE", "$proxy/api/v2/silence/1", null)) }
}
