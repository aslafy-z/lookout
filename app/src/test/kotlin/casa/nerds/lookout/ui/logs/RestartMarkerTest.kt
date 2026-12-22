package casa.nerds.lookout.ui.logs

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a container's restart marker goes: after the last lines of the run that ended, before the first of the new one. */
class RestartMarkerTest {
  private val second = Instant.parse("2026-12-10T08:14:05Z")
  private val now = Instant.parse("2026-12-10T08:14:20Z")

  private fun line(ms: Long, text: String) = LogLine(LogLine.clock(second.plusMillis(ms)), text, second.plusMillis(ms), source = "web", container = "app")

  @Test
  fun aRestartAtOnceComesAfterTheLastLinesOfTheRunThatEnded() {
    // The run crashed at 08:14:05.6 and the new one started within that second: the API says 08:14:05 for both.
    val old = listOf(line(300, "panic: nil map"), line(600, "exit status 2"))
    val fresh = line(800, "starting")
    val at = restartAt(started = second, finished = second, lastOld = second.plusMillis(600), now = now)
    val marker = LogMarker.line("web", LogMarker.Restarted(1), at, "app")
    // The new run's first line can be shown before the read of the pods that finds the restart.
    assertEquals(listOf("panic: nil map", "exit status 2", "", "starting"), LogLine.insertAll(old + fresh, listOf(marker)).map { it.text })
    assertEquals(listOf("panic: nil map", "exit status 2", ""), LogLine.insertAll(old, listOf(marker)).map { it.text })
  }

  @Test
  fun aRestartAfterABackOffIsAtTheStartOfTheNewRun() {
    assertEquals(second.plusSeconds(10), restartAt(started = second.plusSeconds(10), finished = second, lastOld = second.plusMillis(600), now = now))
  }

  @Test
  fun aLineOfTheNewRunIsNotTakenForTheLastOfTheOldOne() {
    // The stream stopped again later, inside the new run: its last line then is not the old run's.
    assertEquals(second, restartAt(started = second, finished = second.minusSeconds(1), lastOld = second.plusMillis(1_500), now = now))
  }

  @Test
  fun withoutAStartItIsAtTheEndOfTheSecondTheRunEnded() {
    assertEquals(second.plusMillis(999), restartAt(started = null, finished = second, lastOld = null, now = now))
    assertEquals(now, restartAt(started = null, finished = null, lastOld = null, now = now))
  }

  @Test
  fun aRestartSeenBeforeItsStreamStoppedWaitsOneReadOfThePods() {
    // The count came first: the stream still reads the run that ended, its last line is not that run's last yet.
    assertEquals(true, restartWaits(ranAgain = false, stopped = false, waited = false))
    // The next read: the stream stopped meanwhile, or it waited once already.
    assertEquals(false, restartWaits(ranAgain = false, stopped = true, waited = true))
    assertEquals(false, restartWaits(ranAgain = false, stopped = false, waited = true))
    // A stream that ended with its container has stopped.
    assertEquals(false, restartWaits(ranAgain = true, stopped = false, waited = false))
  }
}
