package casa.nerds.lookout.ui.logs

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LogReaderTest {
  private fun json(level: String, msg: String) = LogLine("10:00:00", """{"level":"$level","msg":"$msg","member":"polaris"}""")

  @Test
  fun readsStructuredLinesApart() {
    val lines = listOf(json("info", "started"), json("error", "lost leader"))
    val view = LogReader().view(lines, filter = "", raw = false, errorsOnly = false)
    assertTrue(view.structured)
    assertEquals(listOf("started", "lost leader"), view.shown.map { it.text })
    assertEquals(listOf("info", "error"), view.shown.map { it.level })
    assertEquals(1, view.errors)
    assertSame(lines, view.source)
  }

  @Test
  fun rawKeepsTheLinesAsWrittenAndStillOffersStructure() {
    val lines = listOf(json("info", "started"))
    val view = LogReader().view(lines, filter = "", raw = true, errorsOnly = false)
    assertTrue(view.structured)
    assertSame(lines[0], view.shown.single())
  }

  @Test
  fun plainLinesAreShownAsTheyAre() {
    val lines = listOf(LogLine(null, "CUDA error: no kernel image is available"), LogLine(null, "retrying"))
    val view = LogReader().view(lines, filter = "", raw = false, errorsOnly = false)
    assertFalse(view.structured)
    assertSame(lines, view.shown)
    assertEquals(1, view.errors)
  }

  @Test
  fun filtersOnMessageAndFieldsThenKeepsErrorsOnly() {
    val lines = listOf(json("info", "started"), json("error", "lost leader"), json("error", "disk full"), LogLine(null, "plain"))
    val reader = LogReader()
    val byField = reader.view(lines, filter = "polaris", raw = false, errorsOnly = false)
    assertEquals(3, byField.shown.size)
    assertEquals(2, byField.errors)
    val errors = reader.view(lines, filter = "leader", raw = false, errorsOnly = true)
    assertEquals(listOf("lost leader"), errors.shown.map { it.text })
    assertEquals(1, errors.errors)
  }

  @Test
  fun aLineIsFoundAgainUnderOtherFiltersOrTheNearestBeforeIt() {
    val lines = listOf(json("info", "one"), json("error", "two"), json("info", "three"), json("error", "four"), LogLine(null, "five"))
    val reader = LogReader()
    val errors = reader.view(lines, filter = "", raw = false, errorsOnly = true)
    assertEquals(listOf("two", "four"), errors.shown.map { it.text })
    assertEquals(1, rowOf(lines[3].seq, errors.source, errors.shown))
    assertEquals("the filters hide it", 0, rowOf(lines[2].seq, errors.source, errors.shown))
    assertEquals("none shows before it", 0, rowOf(lines[0].seq, errors.source, errors.shown))
    val all = reader.view(lines, filter = "", raw = false, errorsOnly = false)
    assertEquals(3, rowOf(errors.shown[1].seq, all.source, all.shown))
    assertNull("the log no longer has it", rowOf(-1, all.source, all.shown))
    assertNull(rowOf(lines[0].seq, lines, emptyList()))
  }

  @Test
  fun aFollowedLogReadsEachLineOnce() {
    val reader = LogReader()
    val first = listOf(json("info", "one"), json("info", "two"))
    val before = reader.view(first, filter = "", raw = false, errorsOnly = false).shown
    // The next batch drops the oldest line and adds one: the line kept is not read again.
    val after = reader.view(first.drop(1) + json("warn", "three"), filter = "", raw = false, errorsOnly = false).shown
    assertSame(before[1], after[0])
    assertEquals(listOf("two", "three"), after.map { it.text })
  }

  @Test
  fun equalLinesKeepTheirOwnPlace() {
    val twice = json("info", "tick")
    val lines = listOf(twice, twice.copy(), twice)
    val view = LogReader().view(lines, filter = "", raw = false, errorsOnly = false)
    assertEquals(3, view.shown.size)
    // Each a row of its own key, the same line twice too.
    assertEquals(3, view.keys.toSet().size)
  }

  @Test
  fun theNewestLinesTellTheFormat() {
    val banner = List(250) { LogLine(null, "booting $it") }
    assertFalse(LogReader().view(listOf(json("info", "old")) + banner, filter = "", raw = false, errorsOnly = false).structured)
    assertTrue(LogReader().view(banner + json("info", "new"), filter = "", raw = false, errorsOnly = false).structured)
  }

  @Test
  fun aFilterFindsTheLevelOfALineReadApart() {
    val lines = listOf(LogLine.parseService("2026-12-04T10:00:05.123Z\tWARN\tcontroller\tslow"), LogLine.parseService("2026-12-04T10:00:06.123Z\tINFO\tcontroller\tready"), json("warn", "late"))
    val view = LogReader().view(lines, filter = "warn", raw = false, errorsOnly = false)
    assertTrue(view.structured)
    assertEquals(listOf("controller\tslow", "late"), view.shown.map { it.text })
    // A regex across the level and the message, as the line reads.
    assertEquals(listOf("controller\tslow"), LogReader().view(lines, filter = "warn.*slow", raw = false, errorsOnly = false).shown.map { it.text })
  }

  @Test
  fun anErrorAndItsTracebackAreOneFailureShownWholeWithErrorsOnly() {
    val at = Instant.parse("2026-12-07T16:31:42.776Z")
    fun failure(from: Instant) =
      listOf(
        LogLine("16:31:42", "[12/07/26 16:31:42] ERROR    Exception in ASGI application", instant = from),
        LogLine("16:31:42", "  File \"/usr/src/app/main.py\", line 118, in predict", instant = from.plusMillis(1)),
        LogLine("16:31:42", "onnxruntime.capi.onnxruntime_pybind11_state.RuntimeException: [ONNXRuntimeError] : 6 : RUNTIME_EXCEPTION", instant = from.plusMillis(2)),
        LogLine("16:31:42", "CUDA error: no kernel image is available for execution on the device", instant = from.plusMillis(2)),
      )
    val quiet = LogLine("16:31:43", "INFO     Loaded model", instant = at.plusSeconds(1))
    val lines = failure(at) + quiet + failure(at.plusSeconds(3))
    val reader = LogReader()
    assertEquals(2, reader.view(lines, filter = "", raw = false, errorsOnly = false).errors)
    val errors = reader.view(lines, filter = "", raw = false, errorsOnly = true)
    assertEquals(2, errors.errors)
    assertEquals(lines - quiet, errors.shown)
  }
}
