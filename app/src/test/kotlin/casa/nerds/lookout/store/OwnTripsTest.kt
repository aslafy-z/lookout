package casa.nerds.lookout.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnTripsTest {
  private val trips = OwnTrips()

  @Test
  fun aTripAwayIsExcusedOnce() {
    trips.announce()
    trips.onLeave()
    assertTrue(trips.onReturn())
    trips.onLeave()
    assertFalse(trips.onReturn())
  }

  @Test
  fun aPromptDrawnOverTheAppExcusesNoLaterAbsence() {
    trips.announce()
    trips.over(confirmed = true)
    trips.onLeave()
    assertFalse(trips.onReturn())
  }

  @Test
  fun aPromptConfirmedOnAnotherScreenIsExcusedWhenItAnswersFirst() {
    trips.announce()
    trips.onLeave()
    trips.over(confirmed = true)
    assertTrue(trips.onReturn())
  }

  @Test
  fun leavingInTheMiddleOfAPromptIsNotExcused() {
    trips.announce()
    trips.onLeave()
    trips.over(confirmed = false)
    assertFalse(trips.onReturn())
  }
}
