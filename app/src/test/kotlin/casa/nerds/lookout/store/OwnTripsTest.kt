package casa.nerds.lookout.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnTripsTest {
  private val trips = OwnTrips()

  @Test
  fun aTripAwayIsExcusedOnce() {
    trips.announce()
    trips.onLeave()
    assertTrue(trips.onReturn(SHORT, LIMIT))
    trips.onLeave()
    assertFalse(trips.onReturn(SHORT, LIMIT))
  }

  @Test
  fun aPromptDrawnOverTheAppExcusesNoLaterAbsence() {
    trips.announce()
    trips.over(confirmed = true)
    trips.onLeave()
    assertFalse(trips.onReturn(SHORT, LIMIT))
  }

  @Test
  fun aPromptConfirmedOnAnotherScreenIsExcusedWhenItAnswersFirst() {
    trips.announce()
    trips.onLeave()
    trips.over(confirmed = true)
    assertTrue(trips.onReturn(SHORT, LIMIT))
  }

  @Test
  fun leavingInTheMiddleOfAPromptIsNotExcused() {
    trips.announce()
    trips.onLeave()
    trips.over(confirmed = false)
    assertFalse(trips.onReturn(SHORT, LIMIT))
  }

  @Test
  fun aShareSheetClosedOverTheAppExcusesNoLaterAbsence() {
    trips.announce()
    trips.onCovered()
    trips.onUncovered()
    trips.onCovered()
    trips.onLeave()
    assertFalse(trips.onReturn(SHORT, LIMIT))
  }

  @Test
  fun aTripAnnouncedAsTheAppComesToTheFrontIsExcused() {
    trips.announce()
    trips.onUncovered()
    trips.onCovered()
    trips.onLeave()
    assertTrue(trips.onReturn(SHORT, LIMIT))
  }

  @Test
  fun aTripLongerThanTheLimitIsNotExcused() {
    trips.announce()
    trips.onLeave()
    assertFalse(trips.onReturn(LIMIT + 1, LIMIT))
  }

  @Test
  fun aTripOfExactlyTheLimitIsExcused() {
    trips.announce()
    trips.onLeave()
    assertTrue(trips.onReturn(LIMIT, LIMIT))
  }

  @Test
  fun anOverlongTripExcusesNoLaterAbsence() {
    trips.announce()
    trips.onLeave()
    assertFalse(trips.onReturn(LIMIT + 1, LIMIT))
    trips.onLeave()
    assertFalse(trips.onReturn(SHORT, LIMIT))
  }

  @Test
  fun theLimitIsTheLockDelayAndNeverUnderFiveMinutes() {
    assertEquals(300_000L, AppLock.ownTripLimit(0L))
    assertEquals(300_000L, AppLock.ownTripLimit(60_000L))
    assertEquals(900_000L, AppLock.ownTripLimit(900_000L))
  }

  private companion object {
    const val SHORT = 1_000L
    const val LIMIT = 300_000L
  }
}
