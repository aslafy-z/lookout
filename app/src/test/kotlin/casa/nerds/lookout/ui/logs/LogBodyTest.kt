package casa.nerds.lookout.ui.logs

import org.junit.Assert.assertEquals
import org.junit.Test

class LogBodyTest {

  @Test
  fun linesShownStayWhateverIsOnItsWay() {
    assertEquals(LogBody.LINES, logBody(failed = true, reading = true, empty = false))
    assertEquals(LogBody.LINES, logBody(failed = false, reading = true, empty = false))
  }

  @Test
  fun noLineYetShowsTheSkeletonUntilTheAnswer() {
    assertEquals(LogBody.READING, logBody(failed = false, reading = true, empty = true))
    assertEquals(LogBody.EMPTY, logBody(failed = false, reading = false, empty = true))
  }

  @Test
  fun aFailureWithNoLineSaysWhy() {
    assertEquals(LogBody.FAILED, logBody(failed = true, reading = true, empty = true))
    assertEquals(LogBody.FAILED, logBody(failed = true, reading = false, empty = true))
  }
}
