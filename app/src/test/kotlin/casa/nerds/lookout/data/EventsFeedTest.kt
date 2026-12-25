package casa.nerds.lookout.data

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.ObjectMeta
import casa.nerds.lookout.store.EventsSnapshot
import casa.nerds.lookout.store.Kept
import java.time.Instant
import java.net.ConnectException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventsFeedTest {

  private fun event(i: Int, at: Instant?) = KubeEvent(metadata = ObjectMeta(name = "e$i", uid = "e$i"), lastTimestamp = at?.toString())

  @Test
  fun eventsOfAnEarlierTimeWaitForTheCluster() {
    val old = EventsFeedState(events = emptyList(), stale = true, asOf = 1_000)
    val later = 1_000 + Resource.BEHIND + 1
    assertTrue(old.behind(later))
    assertFalse("read lately", old.behind(2_000))
    assertFalse("followed", old.copy(connected = true).behind(later))
    assertFalse("nothing is shown", old.copy(events = null).behind(later))
  }

  @Test
  fun aSmallClusterKeepsEveryEvent() {
    val events = (1..10).map { event(it, Instant.parse("2026-12-06T00:00:00Z").plusSeconds(it.toLong())) }
    assertEquals(events, EventsFeed.newest(events))
  }

  @Test
  fun aBusyClusterKeepsTheNewestOnly() {
    val start = Instant.parse("2026-12-06T00:00:00Z")
    val events = (1..EventsFeed.SNAPSHOT_EVENTS + 500).map { event(it, start.plusSeconds(it.toLong())) } + event(0, null)
    val kept = EventsFeed.newest(events)
    assertEquals(EventsFeed.SNAPSHOT_EVENTS, kept.size)
    assertEquals("e${EventsFeed.SNAPSHOT_EVENTS + 500}", kept.first().metadata.name)
    assertEquals("e501", kept.last().metadata.name)
  }

  @Test
  fun eventsAreOldFromWhenTheyWereLastFollowed() {
    // A watch that ran until it failed: the events were current until then.
    assertEquals(12_000L, lostSince(null, connected = true, listedAt = 10_000, now = 12_000))
    // A Retry that fails again keeps the first time, not the list's.
    assertEquals(12_000L, lostSince(12_000, connected = false, listedAt = 10_000, now = 12_500))
    // Never followed since the list (or the saved snapshot): as old as the list.
    assertEquals(10_000L, lostSince(null, connected = false, listedAt = 10_000, now = 12_000))
    assertEquals(null, lostSince(null, connected = false, listedAt = null, now = 12_000))
  }

  @Test
  fun aListThatAnsweredWithNothingKeptBeforeHasAnswered() {
    // Nothing kept on disk and nothing listed in this process: the first list that answers starts the watch, stale on nothing.
    assertTrue(EventsFeedState(events = emptyList(), connected = true).answered)
    assertTrue(EventsFeedState(problem = ReadFailure.of(ConnectException("Connection refused"))).answered)
    assertTrue(EventsFeedState(events = emptyList(), stale = true, asOf = 10_000).answered)
    // Before the first list answered or failed.
    assertFalse(EventsFeedState(stale = true).answered)
  }

  private object Nothing : Kept<EventsSnapshot> {
    override suspend fun read(cluster: String): EventsSnapshot? = null

    override suspend fun keep(cluster: String, value: EventsSnapshot) = Unit
  }

  @Test
  fun eventsAreFollowedAgainOnlyOnceTheWatchAnswers() {
    val watches = AtomicInteger()
    val lists = AtomicInteger()
    val server = MockWebServer()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
          when {
            request.target.startsWith("/apis/authorization.k8s.io/") -> MockResponse(body = """{"status":{"allowed":true}}""")
            "watch=1" !in request.target -> MockResponse(body = """{"metadata":{"resourceVersion":"1"},"items":[]}""").also { lists.incrementAndGet() }
            watches.incrementAndGet() <= 3 -> MockResponse(code = 503, body = "down")
            else -> MockResponse(body = """{"type":"ADDED","object":{"metadata":{"name":"e1","uid":"e1","resourceVersion":"2"},"type":"Warning"}}""" + "\n")
          }
      }
    server.start()
    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    try {
      val client = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient()) { emptyList() }
      val feed = EventsFeed(scope, FetchQueue(), "lab", Nothing, retries = { StreamRetry(first = 5, most = 20) }) { client }
      val states =
        runBlocking {
          withTimeout(20_000) {
            feed.state
              .transformWhile {
                emit(it)
                it.events.isNullOrEmpty()
              }
              .toList()
          }
        }
      val failed = states.filter { it.problem != null }
      assertEquals("each watch that failed says so", 3, failed.size)
      assertEquals("dated by when they were lost, not by the last try", 1, failed.map { it.since }.distinct().size)
      // Followed after the list, lost, and followed again: not in between, as each try starts.
      val connected = states.map { it.connected }.dropWhile { !it }.fold(emptyList<Boolean>()) { all, c -> if (all.lastOrNull() == c) all else all + c }
      assertEquals(listOf(true, false, true), connected)
      assertEquals("the watches go on from the one list", 1, lists.get())
    } finally {
      scope.cancel()
      server.close()
    }
  }

  @Test
  fun eventsThatMayNotBeWatchedAreListedAgain() {
    val lists = AtomicInteger()
    val server = MockWebServer()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
          when {
            request.target.startsWith("/apis/authorization.k8s.io/") -> MockResponse(body = """{"status":{"allowed":true}}""")
            "watch=1" in request.target -> MockResponse(code = 403, body = """{"kind":"Status","message":"events is forbidden: cannot watch","reason":"Forbidden","code":403}""")
            else -> (1..lists.incrementAndGet()).joinToString(",") { """{"metadata":{"name":"e$it","uid":"e$it","resourceVersion":"$it"},"type":"Warning"}""" }.let { MockResponse(body = """{"metadata":{"resourceVersion":"9"},"items":[$it]}""") }
          }
      }
    server.start()
    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    try {
      val client = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient()) { emptyList() }
      val feed = EventsFeed(scope, FetchQueue(), "lab", Nothing, relist = 20) { client }
      val states =
        runBlocking {
          withTimeout(20_000) {
            feed.state
              .transformWhile {
                emit(it)
                it.events.orEmpty().size < 3
              }
              .toList()
          }
        }
      assertEquals("nothing is wrong with a list read again", emptyList<ReadFailure>(), states.mapNotNull { it.problem })
      assertTrue(states.last().connected)
    } finally {
      scope.cancel()
      server.close()
    }
  }
}
