package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
  fun aPageOfOlderLinesThatFailedIsToldAtTheOlderEdgeOnly() {
    val refused = ReadFailure(FailureKind.REFUSED, txt(R.string.read_refused), raw("connection refused"))
    assertEquals(refused, olderFailure(refused, Older.FAILED, hasLines = true))
    // No line to keep: the log's room tells it.
    assertNull(olderFailure(refused, Older.FAILED, hasLines = false))
    // Another failure is not one of older lines.
    assertNull(olderFailure(refused, Older.MORE, hasLines = true))
    // Lines the filters hide all: the room keeps them and tells the older page there, not as the log's failure.
    assertEquals(LogBody.HIDDEN, logBody(failed = true, reading = false, empty = true, hidden = true, olderFailed = true))
  }

  @Test
  fun theTimeColumnFitsTheLongestClock() {
    assertEquals(0, timeChars(emptyList()))
    assertEquals(8, timeChars(listOf(LogLine("04:30:28", "a"), LogLine(null, "b"))))
    // The day of a line is told by a rule, not in the column.
    assertEquals(8, timeChars(listOf(LogLine("04:30:28", "a"), LogLine("12-08 23:59:01", "b"))))
  }
}
