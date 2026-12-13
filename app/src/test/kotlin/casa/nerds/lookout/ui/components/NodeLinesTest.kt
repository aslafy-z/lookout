package casa.nerds.lookout.ui.components

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Point
import casa.nerds.lookout.integrations.StoreUnreachable
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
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
}
