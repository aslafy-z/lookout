package casa.nerds.lookout.store

import org.junit.Assert.assertEquals
import org.junit.Test

class LockReturnTest {
  private val delay = 60_000L

  @Test
  fun aReturnToAnAppStillLockedAsksAgain() {
    assertEquals(LockReturn(locked = true, ask = true), LockReturn.after(enabled = true, locked = true, awayMs = 5_000, delayMs = delay, ownTrip = false))
  }

  @Test
  fun aReturnFromTheAppsOwnPromptNeverAsksAgain() {
    // A PIN screen cancelled: asking again would trap the owner in the prompt.
    assertEquals(LockReturn(locked = true, ask = false), LockReturn.after(enabled = true, locked = true, awayMs = 5_000, delayMs = delay, ownTrip = true))
  }

  @Test
  fun aLongAbsenceLocksAndAsks() {
    assertEquals(LockReturn(locked = true, ask = true), LockReturn.after(enabled = true, locked = false, awayMs = delay, delayMs = delay, ownTrip = false))
  }

  @Test
  fun aShortAbsenceLeavesTheAppOpen() {
    assertEquals(LockReturn(locked = false, ask = false), LockReturn.after(enabled = true, locked = false, awayMs = 5_000, delayMs = delay, ownTrip = false))
  }

  @Test
  fun aReturnWithoutALeaveOrWithTheLockOffAsksNothing() {
    assertEquals(LockReturn(locked = false, ask = false), LockReturn.after(enabled = true, locked = false, awayMs = null, delayMs = delay, ownTrip = false))
    assertEquals(LockReturn(locked = false, ask = false), LockReturn.after(enabled = false, locked = false, awayMs = 3_600_000, delayMs = delay, ownTrip = false))
  }
}
