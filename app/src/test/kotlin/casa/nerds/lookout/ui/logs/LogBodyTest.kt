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
  fun linesTheFiltersHideAreSaidSo() {
    // A live log filtered on a word no line has: not "Live" alone, as if the log were quiet.
    assertEquals(LogBody.HIDDEN, logBody(failed = false, reading = false, empty = true, hidden = true))
    assertEquals(LogBody.READING, logBody(failed = false, reading = true, empty = true, hidden = true))
  }

  @Test
  fun aFailureWithNoLineSaysWhy() {
    assertEquals(LogBody.FAILED, logBody(failed = true, reading = true, empty = true))
    assertEquals(LogBody.FAILED, logBody(failed = true, reading = false, empty = true))
  }

  @Test
  fun theTimeColumnFitsTheLongestTime() {
    assertEquals(0, timeChars(emptyList()))
    assertEquals(8, timeChars(listOf(LogLine("04:30:28", "a"), LogLine(null, "b"))))
    assertEquals(14, timeChars(listOf(LogLine("04:30:28", "a"), LogLine("12-08 23:59:01", "b"))))
  }
}
