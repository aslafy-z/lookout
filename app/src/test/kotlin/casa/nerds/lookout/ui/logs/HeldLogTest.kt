package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Held
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.text.raw
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class HeldLogTest {
  private val offline = ReadFailure(FailureKind.OFFLINE, raw("offline"), raw("no network"))

  private fun lines(n: Int) = List(n) { LogLine.parse("line $it") }

  @Test
  fun aLiveLogIsHeldByItsNewestLinesNotFollowed() {
    val shown = LogsUiState(lines = lines(HELD_LOG_LINES + 20), follow = true, loading = false, older = Older.START)
    val held = shown.toHold()!!
    assertEquals(HELD_LOG_LINES, held.lines.size)
    assertEquals("line 20", held.lines.first().text)
    assertFalse(held.follow)
    // Lines were cut: older ones are there to read back again.
    assertEquals(Older.MORE, held.older)
  }

  @Test
  fun nothingWorthShowingAgainIsNotHeld() {
    assertNull(LogsUiState(lines = emptyList()).toHold())
    assertNull(LogsUiState(lines = lines(3), history = true).toHold())
    assertNull(LogsUiState(lines = lines(3), previous = true).toHold())
    assertNull(LogsUiState(lines = lines(3), heldSince = Instant.EPOCH).toHold())
  }

  @Test
  fun aLogThatCannotBeOpenedShowsWhatWasHeldDated() {
    val held = LogsUiState(lines = lines(3)).toHold()!!
    val left = Instant.parse("2026-12-12T21:53:00Z")
    val shown = LogsUiState().failedOpening(offline, Held.Value(held, left.toEpochMilli()))
    assertEquals(held.lines, shown.lines)
    assertEquals(left, shown.heldSince)
    assertEquals(offline, shown.error)
    assertFalse(shown.loading)
  }

  @Test
  fun aLogOpenedOnTheHourOfAnAlertKeepsThatHour() {
    val hour = MetricWindow(MetricWindow.HOUR.duration, Instant.parse("2026-12-12T03:05:00Z"))
    val shown = LogsUiState(window = hour).failedOpening(offline, Held.Value(LogsUiState(lines = lines(3)).toHold()!!, 0L))
    assertEquals(hour, shown.window)
  }

  @Test
  fun aLogWithLinesOrNothingHeldKeepsWhatItHas() {
    val own = LogsUiState(lines = lines(2))
    val held = Held.Value<Any>(LogsUiState(lines = lines(5)), 0L)
    assertSame(own.lines, own.failedOpening(offline, held).lines)
    assertNull(own.failedOpening(offline, held).heldSince)
    assertEquals(emptyList<LogLine>(), LogsUiState().failedOpening(offline, null).lines)
  }
}
