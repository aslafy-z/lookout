package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.integrations.StoredLine
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a log store stops for a pod whose own log goes on. */
class StoreLagTest {
  private val now = Instant.parse("2026-12-24T14:00:00Z")
  private val from = now.minusSeconds(3600)

  private fun stored(minutes: Long, pod: String = "web-0", container: String? = "app") = StoredLine(now.minusSeconds(minutes * 60), "kept", pod, container)

  private fun log(vararg minutes: Long) = minutes.joinToString("") { "${now.minusSeconds(it * 60)} line\n" }

  /** The start of [log] from [since] on, to the second, as the API gives it. */
  private fun past(log: String, since: Instant) =
    log.lineSequence().filter { it.isNotEmpty() && Instant.parse(it.substringBefore(' ')) >= since.truncatedTo(ChronoUnit.SECONDS) }.joinToString("\n").take(StoreLag.BYTES)

  private fun marks(vararg stored: StoredLine, sources: List<LogStream> = listOf(LogStream("web-0", "app")), tagged: Boolean = false, asked: MutableList<Pair<LogStream, Instant>> = mutableListOf(), read: (LogStream) -> String) =
    runBlocking {
      StoreLag.marks(sources, stored.toList(), tagged, from, "Loki", now) { source, since ->
        asked += source to since
        past(read(source), since)
      }
    }.map { Triple(it.source, it.container, it.instant) }

  @Test
  fun aStoreThatStopsSaysWhere() {
    val asked = mutableListOf<Pair<LogStream, Instant>>()
    assertEquals(listOf(Triple("web-0", null, now.minusSeconds(29 * 60))), marks(stored(30), stored(31), asked = asked) { log(30, 29, 1) })
    assertEquals(listOf(LogStream("web-0", "app") to now.minusSeconds(30 * 60 - 2)), asked)
  }

  @Test
  fun aPodThatWritesMuchInTheLastSecondKeptIsMarkedToo() {
    val second = (0..<200).joinToString("") { "${now.minusSeconds(30 * 60).plusMillis(it * 9L)} GET /healthz 200\n" }
    assertEquals(listOf(Triple("web-0", null, now.minusSeconds(29 * 60))), marks(stored(30)) { second + log(29, 1) })
  }

  @Test
  fun aPodThatWroteNoMoreIsQuiet() {
    assertEquals(emptyList<Any>(), marks(stored(30)) { log(30) })
    assertEquals(emptyList<Any>(), marks(stored(30)) { "" })
    // Written since, and on its way to the store.
    assertEquals(emptyList<Any>(), marks(stored(30)) { log(30, 2) })
  }

  @Test
  fun aStoreThatKeepsUpIsNotCheckedAndALogNotReadSaysNothing() {
    val asked = mutableListOf<Pair<LogStream, Instant>>()
    assertEquals(emptyList<Any>(), marks(stored(1), asked = asked) { log(1) })
    assertEquals(emptyList<Any>(), asked)
    assertEquals(emptyList<Any>(), marks(stored(30)) { throw IOException("timeout") })
  }

  @Test
  fun eachPodIsComparedWithItsOwnLines() {
    val sources = listOf(LogStream("web-0", "app"), LogStream("web-1", "app"), LogStream("web-1", "proxy"))
    val asked = mutableListOf<Pair<LogStream, Instant>>()
    val found = marks(stored(1), stored(1, "web-1", "proxy"), stored(20, "web-1"), sources = sources, tagged = true, asked = asked) { log(20, 10) }
    assertEquals(listOf(Triple("web-1", "app", now.minusSeconds(600))), found)
    assertEquals(listOf(sources[1] to now.minusSeconds(20 * 60 - 2)), asked)
    // Nothing kept of it: it is asked from where the lines shown start.
    assertEquals(listOf(Triple("web-0", null, now.minusSeconds(40 * 60))), marks { log(40, 10) })
  }
}
