package casa.nerds.lookout.kube

import casa.nerds.lookout.testing.FakeServer
import java.io.IOException
import mockwebserver3.MockResponse
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What becomes of a call the API server turns away for now. */
class BusyServerTest {
  private val server = FakeServer()

  /** How long the calls waited, in milliseconds. */
  private var waited = 0L

  private val client = OkHttpClient.Builder().addInterceptor(BusyServer { waited += it }).apply { server.client.interceptors.forEach(::addInterceptor) }.build()

  private fun busy(after: String? = "1") {
    val status = """{"kind":"Status","code":429,"reason":"TooManyRequests","message":"storage is (re)initializing"}"""
    server.enqueue(MockResponse.Builder().code(429).apply { if (after != null) addHeader("Retry-After", after) }.body(status).build())
  }

  private fun read(path: String = "/api/v1/pods"): Response = client.newCall(Request.Builder().url(server.url(path)).build()).execute()

  @Test
  fun aReadIsAskedAgainWhenTheServerSaysTo() {
    busy()
    busy("2")
    server.enqueue(MockResponse(body = """{"items":[]}"""))
    read().use { assertEquals("""{"items":[]}""", it.body.string()) }
    assertEquals(3_000L, waited)
    assertEquals(3, server.requestCount)
  }

  @Test
  fun aReadWaitsNoLongerThanItsPatience() {
    repeat(20) { busy("4") }
    read().use { assertEquals("storage is (re)initializing", KubeApiException.from(it).message) }
    assertEquals("4 s twice, a third would be past 10 s", 8_000L, waited)
    assertEquals(3, server.requestCount)
  }

  @Test
  fun anAnswerWithoutATimeIsGivenAsItIs() {
    busy(after = null)
    read().use { assertEquals(429, it.code) }
    busy("Fri, 25 Dec 2026 00:00:00 GMT")
    read().use { assertEquals(429, it.code) }
    assertEquals(0L, waited)
  }

  @Test
  fun aWriteAndAServiceBehindTheProxyAreAskedOnce() {
    busy()
    client.newCall(Request.Builder().url(server.url("/api/v1/namespaces/shop/pods/web/eviction")).post("{}".toRequestBody()).build()).execute().use { assertEquals(429, it.code) }
    busy()
    read("/api/v1/namespaces/monitoring/services/prometheus:9090/proxy/api/v1/query").use { assertEquals(429, it.code) }
    assertEquals(0L, waited)
    assertEquals(2, server.requestCount)
  }

  @Test
  fun aProbeTakesTheRefusalForAnAnswer() {
    busy("5")
    client.newCall(Request.Builder().url(server.url("/version")).tag(KubeClient.Probe::class.java, KubeClient.Probe).build()).execute().use { assertEquals(429, it.code) }
    assertEquals(0L, waited)
    assertEquals(1, server.requestCount)
  }

  @Test
  fun aCallNoLongerWantedStopsWaiting() {
    repeat(5) { busy("5") }
    val call = client.newBuilder().apply { interceptors()[0] = BusyServer { throw AssertionError("it waits") } }.build().newCall(Request.Builder().url(server.url("/api/v1/pods")).build())
    call.cancel()
    assertTrue(runCatching { call.execute() }.exceptionOrNull() is IOException)
  }
}
