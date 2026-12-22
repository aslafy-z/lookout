package casa.nerds.lookout.kube

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FollowLogsTest {
  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  @Test
  fun aQuietStreamOverHttp1EndsAsIdle() {
    // The first line, then nothing for longer than the stream may stay quiet.
    server.enqueue(MockResponse.Builder().body("2026-12-09T05:51:00Z a\n2026-12-09T05:51:01Z b\n").throttleBody(23, 5, TimeUnit.SECONDS).build())
    val client = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient())
    val got = ArrayList<String>()
    val failure = runCatching { runBlocking { client.followLogs("default", "web", null, tailLines = 0, idleMs = 300).collect { got += it } } }.exceptionOrNull()
    assertEquals(listOf("2026-12-09T05:51:00Z a"), got)
    assertTrue("$failure", failure is StreamIdleException)
  }

  @Test
  fun aQuietWatchOverHttp1EndsAsIfTheServerClosedIt() {
    val event = """{"type":"BOOKMARK","object":{"metadata":{"resourceVersion":"50"}}}""" + "\n"
    server.enqueue(MockResponse.Builder().body(event + event).throttleBody(event.length.toLong(), 5, TimeUnit.SECONDS).build())
    val client = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient())
    var answered = 0
    val got = runBlocking { client.watch("/api/v1/events", "42", KubeEvent.serializer(), answered = { answered++ }, idleMs = 300).toList() }
    assertEquals(listOf(WatchEvent.Bookmark("50")), got)
    assertEquals(1, answered)
  }

  @Test
  fun aStreamThatKeepsTalkingIsNotIdle() {
    server.enqueue(MockResponse.Builder().body("2026-12-09T05:51:00Z a\n2026-12-09T05:51:01Z b\n").build())
    val client = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient())
    val got = runBlocking { client.followLogs("default", "web", null, tailLines = 0, idleMs = 300).toList() }
    assertEquals(2, got.size)
  }
}
