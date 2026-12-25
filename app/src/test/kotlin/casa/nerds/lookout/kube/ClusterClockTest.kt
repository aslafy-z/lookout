package casa.nerds.lookout.kube

import casa.nerds.lookout.navigation.ClusterKey
import casa.nerds.lookout.navigation.target
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okhttp3.Headers.Companion.headersOf
import org.junit.Assert.assertEquals
import org.junit.Test

class ClusterClockTest {
  /** What is told of a server whose answers are dated [offset] from now, none without it. */
  private fun read(offset: Duration?): List<AttentionItem> = asking(offset) { ClusterClock.read(it) }

  private fun <T> asking(offset: Duration?, ask: suspend (KubeClient) -> T): T {
    val server = FakeServer()
    val date = offset?.let { headersOf("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format((Instant.now() + it).atOffset(ZoneOffset.UTC))) } ?: headersOf()
    server.dispatcher = { MockResponse(code = 403, headers = date, body = "{}") }
    return runBlocking { ask(KubeClient(server.url("").toString().trimEnd('/'), server.client)) }
  }

  @Test
  fun theTimeOfTheClusterIsThatOfItsServer() {
    fun behind(offset: Duration?) = Duration.between(asking(offset) { ClusterClock.now(it) }, Instant.now()).toMinutes()
    assertEquals("a device ahead of it", 12L, behind(Duration.ofSeconds(-12 * 60 - 30)))
    assertEquals("a server that gives no date", 0L, behind(null))
  }

  @Test
  fun clocksThatDifferAreToldByTheDateOfAnyAnswer() {
    assertEquals(listOf(AttentionItem.ClocksApart(12)), read(Duration.ofSeconds(-12 * 60 - 30)))
    val behind = read(Duration.ofSeconds(5 * 60 + 30)).single()
    assertEquals(AttentionItem.ClocksApart(-5), behind)
    assertEquals("This device is 5 min behind the cluster", AttentionItem.ClocksApart(-5).said.en())
    assertEquals("This device is 2 h ahead of the cluster", AttentionItem.ClocksApart(125).said.en())
    assertEquals(ClusterKey("lab"), behind.target("lab"))
  }

  @Test
  fun aSlowAnswerOrADeviceThatSleptMeanwhileIsNoGap() {
    val sent = 1_798_185_600_000L
    fun told(dated: Long, received: Long) = ClusterClock.told(ClusterClock.Answer(sent, sent + dated * 60_000, sent + received * 60_000))
    assertEquals(emptyList<AttentionItem>(), told(dated = 0, received = 10))
    assertEquals(emptyList<AttentionItem>(), told(dated = 10, received = 10))
    assertEquals("it slept, and is ahead", listOf(AttentionItem.ClocksApart(5)), told(dated = -5, received = 10))
    assertEquals("it slept, and is behind", listOf(AttentionItem.ClocksApart(-5)), told(dated = 15, received = 10))
  }

  @Test
  fun closeClocksAndAServerThatGivesNoDateTellNothing() {
    assertEquals(emptyList<AttentionItem>(), read(Duration.ofSeconds(-90)))
    assertEquals(emptyList<AttentionItem>(), read(Duration.ofSeconds(90)))
    assertEquals(emptyList<AttentionItem>(), read(null))
  }
}
