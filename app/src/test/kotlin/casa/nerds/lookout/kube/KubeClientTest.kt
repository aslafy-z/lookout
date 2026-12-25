package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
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

class KubeClientTest {

  private val server = MockWebServer()

  @Before fun start() = server.start()

  @After fun stop() = server.close()

  private fun client() = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient())

  private val eventJson =
    """{"metadata":{"name":"e1","namespace":"media","uid":"u1","resourceVersion":"11"},""" +
      """"involvedObject":{"kind":"Pod","name":"p"},"reason":"BackOff","type":"Warning","count":7,""" +
      """"lastTimestamp":"2026-12-04T14:06:00Z","unknownField":true}"""

  @Test
  fun listsEventsAndKeepsTheResourceVersion() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"42"},"items":[$eventJson]}"""))
    val list = client().listEvents()
    assertEquals("42", list.metadata.resourceVersion)
    assertEquals(7, list.items.single().occurrences)
    assertEquals("/api/v1/events?limit=500", server.takeRequest().target)
  }

  @Test
  fun anEmptyListTheServerWritesAsNullIsEmpty() = runTest {
    server.enqueue(MockResponse(body = """{"kind":"PartialObjectMetadataList","apiVersion":"meta.k8s.io/v1","metadata":{"resourceVersion":"524853362"},"items":null}"""))
    assertEquals(emptyList<IndexedObject>(), client().listMetadata(ResourceType("CephClient", "ceph.rook.io", "v1", "cephclients", namespaced = true)))
  }

  @Test
  fun aPodListWithARowUnlikeTheOthersIsAskedForAgainAndReadRowByRow() = runTest {
    // The labels of the second pod are no map: the whole list does not decode, its row still reads.
    val table =
      """{"kind":"Table","columnDefinitions":[{"name":"Name"},{"name":"Ready"},{"name":"Status"},{"name":"Restarts"}],"rows":[""" +
        """{"cells":["a","1/1","Running","0"],"object":{"metadata":{"name":"a","namespace":"web"}}},""" +
        """{"cells":["b","1/1","Running","0"],"object":{"metadata":{"name":"b","namespace":"web","labels":[1]}}}]}"""
    repeat(2) { server.enqueue(MockResponse(body = table)) }
    assertEquals(listOf("web" to "a", "web" to "b"), client().podSummaries().map { it.namespace to it.name })
    assertEquals(2, server.requestCount)
  }

  @Test
  fun asksForTheEventsAboutAnObjectByKindAndName() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"42"},"items":[$eventJson]}"""))
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"42"},"items":[]}"""))
    assertEquals(1, client().eventsAbout("media", "Pod", "p").items.size)
    assertEquals("/api/v1/namespaces/media/events?fieldSelector=involvedObject.kind%3DPod%2CinvolvedObject.name%3Dp", server.takeRequest().target)
    client().eventsAbout(null, "Node", "polaris")
    assertEquals("/api/v1/events?fieldSelector=involvedObject.kind%3DNode%2CinvolvedObject.name%3Dpolaris", server.takeRequest().target)
  }

  @Test
  fun asksForTheEventsOfOneReasonAboutAnyPod() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{},"items":[$eventJson]}"""))
    assertEquals(1, client().podEvents("media", "Preempted").size)
    assertTrue(server.takeRequest().target.contains("fieldSelector=involvedObject.kind%3DPod%2Creason%3DPreempted"))
  }

  // The API server lists by namespace: what one page leaves out is always the end of the alphabet.
  @Test
  fun theWarningsOfTheBackgroundCheckAreReadToTheLastPage() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"9","continue":"abc"},"items":[{"metadata":{"name":"w1","namespace":"apps","uid":"u1"},"type":"Warning"}]}"""))
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"9"},"items":[{"metadata":{"name":"w2","namespace":"shop","uid":"u2"},"type":"Warning"}]}"""))
    assertEquals(listOf("u1", "u2"), client().warningEvents().map { it.metadata.uid })
    assertEquals("/api/v1/events?limit=500&fieldSelector=type%3DWarning", server.takeRequest().target)
    assertEquals("/api/v1/events?limit=500&fieldSelector=type%3DWarning&continue=abc", server.takeRequest().target)
  }

  @Test
  fun listsTheEventsOfOneKindInPages() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"40","continue":"a+b"},"items":[$eventJson]}"""))
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"40"},"items":[$eventJson]}"""))
    assertEquals(2, client().listEvents("media", "Pod").items.size)
    assertEquals("/api/v1/namespaces/media/events?limit=500&fieldSelector=involvedObject.kind%3DPod", server.takeRequest().target)
    assertEquals("/api/v1/namespaces/media/events?limit=500&fieldSelector=involvedObject.kind%3DPod&continue=a%2Bb", server.takeRequest().target)
  }

  @Test
  fun followsContinueTokensAcrossPages() = runTest {
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"40","continue":"a+b"},"items":[$eventJson]}"""))
    server.enqueue(MockResponse(body = """{"metadata":{"resourceVersion":"40"},"items":[$eventJson]}"""))
    val list = client().listEvents()
    assertEquals(2, list.items.size)
    assertEquals("40", list.metadata.resourceVersion)
    server.takeRequest()
    assertEquals("/api/v1/events?limit=500&continue=a%2Bb", server.takeRequest().target)
  }

  @Test
  fun followResumesFromTheSecondOfTheLastLine() = runTest {
    server.enqueue(MockResponse(body = "2026-12-04T10:00:05.5Z again\n"))
    val lines = client().followLogs("media", "web-1", "app", tailLines = 0, since = java.time.Instant.parse("2026-12-04T10:00:05.5Z")).toList()
    assertEquals(listOf("2026-12-04T10:00:05.5Z again"), lines)
    assertEquals(
      "/api/v1/namespaces/media/pods/web-1/log?timestamps=true&sinceTime=2026-12-04T10%3A00%3A05Z&container=app&follow=true",
      server.takeRequest().target,
    )
  }

  @Test
  fun followedLogsLeaveReadsTheirThreads(): Unit = runBlocking {
    // More streams than the 64 threads of Dispatchers.IO, each waiting on its next line.
    val streams = 72
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
          if ("follow=true" in request.target) MockResponse.Builder().body("2026-12-04T10:00:00Z start\n".repeat(100)).throttleBody(1, 1, TimeUnit.SECONDS).build()
          else MockResponse(body = """{"resourceVersion":"7"}""")
      }
    val client = client()
    val followers = CoroutineScope(Dispatchers.Default)
    try {
      repeat(streams) { i -> followers.launch { client.followLogs("media", "web-$i", "app", tailLines = 0).collect {} } }
      withTimeout(20_000) { while (server.requestCount < streams) delay(50) }
      assertEquals("7", withTimeout(5_000) { client.get("/api/v1/namespaces", ListMeta.serializer()) }.resourceVersion)
    } finally {
      followers.cancel()
    }
  }

  @Test
  fun keepsWhatAProxiedServiceSaid() = runTest {
    server.enqueue(MockResponse(code = 429, body = "cannot handle more than 8 concurrent search requests during 10s\n"))
    val error = runCatching { client().get("/api/v1/namespaces/m/services/vmselect:8481/proxy/x", ListMeta.serializer()) }.exceptionOrNull() as KubeApiException
    assertEquals(429, error.code)
    assertEquals("HTTP 429: cannot handle more than 8 concurrent search requests during 10s", error.en())
  }

  @Test
  fun streamsWatchLines() = runTest {
    val body =
      """{"type":"ADDED","object":$eventJson}""" + "\n" +
        """{"type":"BOOKMARK","object":{"kind":"Event","metadata":{"resourceVersion":"50"}}}""" + "\n" +
        """{"type":"ERROR","object":{"kind":"Status","code":410,"message":"too old resource version"}}""" + "\n"
    server.enqueue(MockResponse(body = body))
    val events = client().watchEvents("42").toList()
    assertTrue(events[0] is WatchEvent.Added)
    assertEquals(WatchEvent.Bookmark("50"), events[1])
    assertEquals(WatchEvent.Error(410, raw("too old resource version")), events[2])
    assertEquals("/api/v1/events?watch=1&allowWatchBookmarks=true&resourceVersion=42", server.takeRequest().target)
  }

  @Test
  fun anEventItCannotReadIsSkippedWithItsResourceVersion() = runTest {
    val body =
      """{"type":"MODIFIED","object":{"metadata":{"name":"e2","uid":"u2","resourceVersion":"57"},"count":"many"}}""" + "\n" +
        """{"type":"RENAMED","object":{"metadata":{"resourceVersion":"58"}}}""" + "\n" +
        "not json\n" +
        """{"type":"ADDED","object":$eventJson}""" + "\n"
    server.enqueue(MockResponse(body = body))
    val events = client().watchEvents("42").toList()
    assertEquals(listOf(WatchEvent.Skipped("57"), WatchEvent.Skipped("58"), WatchEvent.Skipped(null)), events.take(3))
    assertTrue(events[3] is WatchEvent.Added)
  }

  @Test
  fun anErrorItCannotReadStillEndsTheWatch() {
    assertEquals(0 to "watch error", (KubeClient.decodeWatchLine("""{"type":"ERROR","object":{"code":"gone"}}""", KubeEvent.serializer()) as WatchEvent.Error).let { it.code to it.message.en() })
  }

  @Test
  fun reportsApiErrorsWithTheServerMessage() = runTest {
    server.enqueue(MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"events is forbidden"}"""))
    val error = runCatching { client().listEvents() }.exceptionOrNull() as KubeApiException
    assertEquals(403, error.code)
    assertEquals("events is forbidden", error.en())
  }
}
