package casa.nerds.lookout.ui.components

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Point
import casa.nerds.lookout.integrations.StoreUnreachable
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NodeLinesTest {

  private val point = Point(Instant.parse("2026-12-10T12:00:00Z"), 0.4)

  @Test
  fun aSecondLineThatFailsLeavesTheFirstDrawn() = runTest {
    val lines = readLines(listOf({ listOf(point) }, { throw StoreUnreachable(txt(R.string.metrics_store_timeout, "VictoriaMetrics", 8L)) }))
    assertEquals(listOf(listOf(point), emptyList<Point>()), lines)
  }

  @Test
  fun aFirstLineThatFailsFailsTheRead() = runTest {
    try {
      readLines(listOf({ throw IllegalStateException("422") }, { listOf(point) }))
      fail("the read should fail")
    } catch (e: IllegalStateException) {
      assertEquals("422", e.message)
    }
  }

  @Test
  fun aCancelledSecondLineIsNotTakenForAnEmptyOne() = runTest {
    try {
      readLines(listOf({ listOf(point) }, { throw CancellationException("gone") }))
      fail("cancellation should go through")
    } catch (_: CancellationException) {
      // Gone through, as it should.
    }
  }

  @Test
  fun aSeriesFoundAbsentIsRememberedUntilARetry() {
    val memory = SeriesMemory()
    assertNull(memory.state("a"))
    memory.saw("a", present = false, readAt = 1)
    assertEquals(false, memory.state("a"))
    // Its slow read finds the series after all: shown from then on.
    memory.saw("a", present = true, readAt = 2)
    assertEquals(true, memory.state("a"))
    memory.saw("b", present = true, readAt = 3)
    memory.saw("c", present = false, readAt = 4)
    // A Retry asks again whatever was found absent, and keeps what was found.
    memory.forgetAbsent(now = 10)
    assertNull(memory.state("c"))
    assertEquals(true, memory.state("b"))
  }

  @Test
  fun onlyAnAnswerReadAfterARetryTellsPresence() {
    val memory = SeriesMemory()
    memory.saw("c", present = false, readAt = 4)
    memory.forgetAbsent(now = 10)
    // The empty answer the read still holds was read before the Retry: it says nothing new.
    memory.saw("c", present = false, readAt = 4)
    assertNull(memory.state("c"))
    memory.saw("c", present = true, readAt = 11)
    assertEquals(true, memory.state("c"))
  }

  @Test
  fun aChartKnownAbsentKeepsItsReadPolledSlowly() {
    assertEquals(30_000L, seriesPoll(known = null, poll = 30_000L))
    assertEquals(30_000L, seriesPoll(known = true, poll = 30_000L))
    assertEquals(casa.nerds.lookout.data.ClusterData.SLOW_POLL, seriesPoll(known = false, poll = 30_000L))
    // A settled window is read once, never sooner because its series are absent.
    assertEquals(Long.MAX_VALUE, seriesPoll(known = false, poll = Long.MAX_VALUE))
  }

  @Test
  fun twoClustersNeverShareWhatWasLearnt() {
    assertNotEquals(seriesKey("kind-a", null, "fs|worker-1"), seriesKey("kind-b", null, "fs|worker-1"))
    assertEquals(seriesKey("kind-a", null, "fs|worker-1"), seriesKey("kind-a", null, "fs|worker-1"))
  }

  @Test
  fun aChartNotYetKnownShowsNoPlaceholder() {
    // On its first read, a chart that may not exist takes no room until it has something to draw.
    assertEquals(OptionalCard.HIDE, optionalCard(known = null, answered = false, empty = false, failed = false))
    assertEquals(OptionalCard.SHOW, optionalCard(known = null, answered = true, empty = false, failed = false))
    assertEquals(OptionalCard.HIDE, optionalCard(known = null, answered = true, empty = true, failed = false))
    // A failure is told, so a query the store refuses does not vanish without a word.
    assertEquals(OptionalCard.SHOW, optionalCard(known = null, answered = false, empty = false, failed = true))
    // Known to exist: its card holds the room while another window is read.
    assertEquals(OptionalCard.SHOW, optionalCard(known = true, answered = false, empty = false, failed = false))
    // Known absent: read slowly, never shown while it answers nothing.
    assertEquals(OptionalCard.HIDE, optionalCard(known = false, answered = false, empty = false, failed = false))
    assertEquals(OptionalCard.HIDE, optionalCard(known = false, answered = true, empty = true, failed = false))
    assertTrue(optionalCard(known = false, answered = true, empty = false, failed = false) == OptionalCard.SHOW)
  }

  @Test
  fun theFullestFourFilesystemsComeFirst() {
    fun fs(mount: String, vararg fill: Double) = casa.nerds.lookout.integrations.Series(mapOf("mountpoint" to mount), fill.mapIndexed { i, v -> Point(point.time.plusSeconds(60L * i), v) })
    val series = listOf(fs("/a", 10.0, 20.0), fs("/b", 90.0, 50.0), fs("/c", 30.0, Double.NaN), fs("/d", 70.0), fs("/e", 5.0), fs("/f", Double.NaN))
    // By the latest fill read: /b's 50 % before /c's 30 %, a NaN at the end left out; a mount with no number at all is no chart.
    assertEquals(listOf("/d", "/b", "/c", "/a"), fullestMounts(series).map { it.first })
    assertEquals(listOf(10.0, 20.0), fullestMounts(series).last().second.map { it.value })
  }
}
