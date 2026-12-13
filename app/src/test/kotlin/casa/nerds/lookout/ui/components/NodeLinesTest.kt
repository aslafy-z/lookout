package casa.nerds.lookout.ui.components

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Point
import casa.nerds.lookout.integrations.StoreUnreachable
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
    memory.saw("a", present = false)
    assertEquals(false, memory.state("a"))
    // Its slow read finds the series after all: shown from then on.
    memory.saw("a", present = true)
    assertEquals(true, memory.state("a"))
    memory.saw("b", present = true)
    memory.saw("c", present = false)
    // A Retry asks again whatever was found absent, and keeps what was found.
    memory.forgetAbsent()
    assertNull(memory.state("c"))
    assertEquals(true, memory.state("b"))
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
}
