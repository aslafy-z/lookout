package casa.nerds.lookout.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellWindowTest {

  private var now = 0L
  private val window = ShellWindow { now }
  private val app = ShellPlace("file/lab", ExecTarget("media", "web-1", "app"))
  private val sidecar = app.copy(target = app.target.copy(container = "sidecar"))

  @Test
  fun startsLockedAndOpensForTheContainerConfirmed() {
    assertFalse(window.covers(app))
    window.open(app, Confirmed())
    assertTrue(window.covers(app))
    assertEquals(app, window.open.value)
  }

  @Test
  fun anotherContainerOrClusterIsNotCovered() {
    window.open(app, Confirmed())
    assertFalse(window.covers(sidecar))
    assertFalse(window.covers(app.copy(cluster = "file/prod")))
    window.open(sidecar, Confirmed())
    assertFalse(window.covers(app))
  }

  @Test
  fun endsAfterTenMinutesIdle() {
    window.open(app, Confirmed())
    now += ShellWindow.IDLE_MS - 1
    assertTrue(window.covers(app))
    now += 1
    assertFalse(window.covers(app))
    assertNull(window.open.value)
  }

  @Test
  fun activityStartsTheIdleTimeAgain() {
    window.open(app, Confirmed())
    now += ShellWindow.IDLE_MS - 1
    window.active()
    now += ShellWindow.IDLE_MS - 1
    window.expire()
    assertTrue(window.covers(app))
  }

  @Test
  fun endsAfterMoreThanTenMinutesInTheBackground() {
    window.open(app, Confirmed())
    window.onLeave()
    now += ShellWindow.AWAY_MS
    window.onReturn()
    assertTrue(window.covers(app))
    window.onLeave()
    now += ShellWindow.AWAY_MS + 1
    window.onReturn()
    assertFalse(window.covers(app))
  }

  @Test
  fun endsWhileStillInTheBackgroundOnceAskedAfterTenMinutes() {
    window.open(app, Confirmed())
    window.onLeave()
    now += ShellWindow.AWAY_MS
    window.expire()
    assertEquals(app, window.open.value)
    now += 1
    window.expire()
    assertNull(window.open.value)
  }

  @Test
  fun theTimeAwayIsWholeWhateverWasIdleBefore() {
    window.open(app, Confirmed())
    now += ShellWindow.IDLE_MS - 1
    window.onLeave()
    now += ShellWindow.AWAY_MS
    window.expire()
    assertEquals(app, window.open.value)
    window.onReturn()
    now += ShellWindow.IDLE_MS - 1
    assertTrue(window.covers(app))
    now += 1
    assertFalse(window.covers(app))
  }

  @Test
  fun leavingDoesNotOpenAgainWhatSatIdle() {
    window.open(app, Confirmed())
    now += ShellWindow.IDLE_MS
    window.onLeave()
    assertNull(window.open.value)
  }

  @Test
  fun endsWhenClosed() {
    window.open(app, Confirmed())
    window.close()
    assertFalse(window.covers(app))
  }

  @Test
  fun anOperationThatEndedOpensNoWindow() {
    val ended = Confirmed().apply { close() }
    assertTrue(runCatching { window.open(app, ended) }.exceptionOrNull() is NotUnlockedException)
    assertFalse(window.covers(app))
  }
}
