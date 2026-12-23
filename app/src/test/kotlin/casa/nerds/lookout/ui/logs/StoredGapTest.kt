package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.integrations.LogPaging
import casa.nerds.lookout.integrations.StoredLine
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoredGapTest {
  private val t0 = Instant.parse("2026-12-10T08:00:00.000123Z")

  private fun at(i: Int): Instant = t0.plusMillis(i * 10L)

  private fun line(i: Int, pod: String? = "web-1") = LogLine(LogLine.clock(at(i)), "line $i", at(i), source = pod, container = "app")

  private val mark = LogMarker.line("web-1", LogMarker.Skipped, at(2_000).minusNanos(1), "app")

  /** The lines up to 9, the marker, and those from 2000, of a log the node has no more of. */
  private fun state(more: List<LogLine> = emptyList()) =
    LogsUiState(lines = LogLine.merge(listOf((0 until 10).map { line(it) } + mark + (2_000 until 2_010).map { line(it) }, more)), store = "VictoriaLogs", started = setOf(LogStream("web-1", "app").key))

  /** A store that kept [kept], its times cut to the millisecond. */
  private fun store(kept: IntRange): suspend (Instant, Instant) -> List<StoredLine> = { start, before ->
    kept.map { StoredLine(at(it).truncatedTo(ChronoUnit.MILLIS), "line $it", "web-1", "app") }.filter { it.time >= start && it.time < before }.asReversed().take(LogPaging.PAGE)
  }

  private fun LogsUiState.filled(kept: IntRange, room: Int = ReadBack.MAX_LINES, interleaved: Boolean = false): LogsUiState = runBlocking {
    val gap = lines.gapAt(mark)!!
    storedIn(mark.seq, gap, readStored(gap, room, store(kept)), "VictoriaLogs", interleaved, Older.START)
  }

  private fun numbers(lines: List<LogLine>) = lines.filter { it.marker == null }.map { it.text.removePrefix("line ").toInt() }

  @Test
  fun theLinesOfTheStoreTakeTheirPlaceUnderAMarkerThatNamesIt() {
    assertEquals(HoleLook.Stored("VictoriaLogs"), state().holes()[mark.seq])
    val filled = state().filled(0 until 3_000)
    assertEquals((0 until 2_010).toList(), numbers(filled.lines))
    assertEquals(listOf<LogMarker>(LogMarker.FromStore("VictoriaLogs", 1_990)), filled.lines.mapNotNull { it.marker })
    assertEquals(LogMarker.FromStore("VictoriaLogs", 1_990), filled.lines[10].marker)
    assertEquals(Older.START, filled.older)
    assertTrue(filled.lines.filter { it.marker == null }.all { it.source == "web-1" && it.container == "app" })
  }

  @Test
  fun amongOtherPodsTheyGoInByTime() {
    val other = (0 until 2_010 step 100).map { line(it, "web-2") }
    val filled = state(other).filled(0 until 3_000, interleaved = true)
    assertEquals((0 until 2_010).toList(), numbers(filled.lines.filter { it.source == "web-1" }))
    assertEquals(filled.lines.map { it.instant }, filled.lines.map { it.instant }.sortedBy { it })
  }

  @Test
  fun aStoreWithNoneOfThemIsTold() {
    val filled = state().filled(5_000 until 5_001)
    assertEquals(HoleLook.Unstored("VictoriaLogs"), filled.holes()[mark.seq])
    assertEquals(state().lines.size, filled.lines.size)
  }

  @Test
  fun theMarkerStaysBeforeWhatTheLogHasNoRoomFor() {
    // The newest of the 700 is the line under the marker, which the store has too.
    val filled = state().filled(0 until 3_000, room = 700)
    assertEquals((0 until 10) + (1_301 until 2_010), numbers(filled.lines))
    assertEquals(listOf(LogMarker.Skipped, LogMarker.FromStore("VictoriaLogs", 699)), filled.lines.mapNotNull { it.marker })
    assertEquals(emptyMap<Long, HoleLook>(), filled.holes())
  }

  @Test
  fun withoutAStoreOrALineAboveNothingIsAsked() {
    assertEquals(HoleLook.Gone, state().copy(store = null).holes()[mark.seq])
    val under = state().lines.dropWhile { it.marker == null }
    assertNull(under.gapAt(mark))
    assertEquals(HoleLook.Gone, state().copy(lines = under).holes()[mark.seq])
  }
}
