package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.lazy.LazyListItemInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SparseTimeTest {
  /** [perMinute] lines in each of [minutes] minutes from 04:00, at seconds 0, 1, 2, ... */
  private fun log(perMinute: Int, minutes: Int): List<LogLine> =
    (0 until minutes).flatMap { m -> (0 until perMinute).map { s -> LogLine("04:%02d:%02d".format(m, s), "line $m.$s") } }

  /** Lines that alternate one and two to a minute: 1.5 a minute. */
  private fun oneAndAHalf(minutes: Int): List<LogLine> = (0 until minutes).flatMap { m -> (0 until 1 + m % 2).map { s -> LogLine("04:%02d:%02d".format(m, s), "line $m.$s") } }

  private fun sparse(lines: List<LogLine>, was: Boolean, top: Int? = null) = SparseTime.sparse(lines, SparseTime.window(lines.size, top), was)

  @Test
  fun aLogOfALineAMinuteIsSparse() {
    assertTrue(sparse(log(perMinute = 1, minutes = 60), was = false))
    assertTrue(sparse(oneAndAHalf(minutes = 60), was = false))
  }

  @Test
  fun aBusyLogIsNot() {
    assertFalse(sparse(log(perMinute = 2, minutes = 60), was = false))
    assertFalse(sparse(log(perMinute = 30, minutes = 10), was = false))
  }

  @Test
  fun betweenTwoAndThreeALineKeepsHowItShowed() {
    // 2.5 a minute: neither sparse enough to switch to the full time nor busy enough to switch back.
    val between = (0 until 60).flatMap { m -> (0 until 2 + m % 2).map { s -> LogLine("04:%02d:%02d".format(m, s), "x") } }
    assertFalse(sparse(between, was = false))
    assertTrue(sparse(between, was = true))
    // Three a minute ends it.
    assertFalse(sparse(log(perMinute = 3, minutes = 60), was = true))
  }

  @Test
  fun aLogThatHoversAtTheThresholdDoesNotFlipAsLinesCome() {
    // Lines come at 1, 2 then 3 a minute, 2 on average: a window reads a little under or over 2 as it slides, and the log keeps one way.
    val lines = mutableListOf<LogLine>()
    var was = false
    val ways = mutableListOf<Boolean>()
    for (m in 0 until 90) {
      repeat(1 + m % 3) { s -> lines += LogLine("%02d:%02d:%02d".format(4 + m / 60, m % 60, s), "x") }
      was = sparse(lines, was)
      ways += was
    }
    assertEquals(1, ways.distinct().size)
  }

  @Test
  fun aLineWithoutATimeIsNotCountedAndNoTimeKeepsTheWay() {
    val untimed = List(40) { LogLine(null, "x") }
    assertTrue(sparse(untimed, was = true))
    assertFalse(sparse(untimed, was = false))
    // Markers and lines without a time between sparse lines leave them sparse.
    val mixed = log(perMinute = 1, minutes = 20).flatMap { listOf(it, LogLine(null, "continued")) }
    assertTrue(sparse(mixed, was = false))
  }

  @Test
  fun aFewLinesAreReadToo() {
    // One line: a rule for it alone would double it.
    assertTrue(sparse(log(perMinute = 1, minutes = 1), was = false))
    assertFalse(sparse(log(perMinute = 4, minutes = 1), was = false))
    assertFalse(sparse(emptyList(), was = false))
  }

  @Test
  fun theWindowIsTheNewestLinesWhenFollowedElseFromTheTopLine() {
    assertEquals(70 until 100, SparseTime.window(100, top = null))
    assertEquals(10 until 40, SparseTime.window(100, top = 10))
    // Near the newest line, the newest lines: as many whatever how many rows show.
    assertEquals(70 until 100, SparseTime.window(100, top = 85))
    assertEquals(0 until 12, SparseTime.window(12, top = 3))
    assertEquals(0 until 0, SparseTime.window(0, top = null))
  }

  @Test
  fun aBusyBurstAboveSparseLinesIsReadWhereTheReaderIs() {
    // A kernel log: a burst at boot, then a line a minute.
    val boot = List(200) { LogLine("04:00:%02d".format(it % 60), "boot $it") }
    val log = boot + log(perMinute = 1, minutes = 60).map { it.copy(time = "05:" + it.time!!.substring(3)) }
    assertTrue(sparse(log, was = false))
    assertFalse(sparse(log, was = true, top = 10))
  }

  @Test
  fun aFullTimeFrameDrawsNoMinuteRule() {
    val line = LogLine("08:14:03", "a")
    val first = LineLook(newMinute = true)
    assertTrue(ruled(LineFrame(7f, 52, full = false, timeChars = 3), first, line))
    assertFalse(ruled(LineFrame(7f, 52, full = true, timeChars = 8), first, line))
    assertFalse(ruled(LineFrame(7f, 52, full = false, timeChars = 3), LineLook(newMinute = false), line))
    assertFalse(ruled(LineFrame(7f, 52, full = false, timeChars = 0), first, LogLine(null, "a")))
    assertEquals("08:14:03", LineFrame(7f, 52, full = true, timeChars = 8).time(line))
  }

  @Test
  fun sparseLinesShowTheFullTimeOnANarrowRow() {
    assertFalse(fullTime(rowChars = 52, sparse = false))
    assertTrue(fullTime(rowChars = 52, sparse = true))
    assertTrue(fullTime(rowChars = 80, sparse = false))
  }

  private fun item(index: Int, offset: Int, size: Int, key: Any = index) =
    object : LazyListItemInfo {
      override val index = index
      override val key = key
      override val offset = offset
      override val size = size
      override val contentType: Any? = null
    }

  @Test
  fun theTopRowIsTheOldestWhoseFootIsUnderTheEdge() {
    // Laid out from the bottom: offsets grow toward older rows.
    val rows = listOf(item(0, 0, 40), item(1, 40, 60), item(2, 100, 60), item(3, 160, 60))
    assertEquals(2, topRow(rows, edge = 150)?.index)
    assertEquals(3, topRow(rows, edge = 160)?.index)
    assertNull(topRow(emptyList(), edge = 150))
    // Only a line: the row of older lines over them is passed.
    val older = rows + item(4, 220, 40, key = "older")
    assertEquals(3, topRow(older, edge = 400) { it != "older" }?.index)
  }

  @Test
  fun theSwitchKeepsTheTopLineWhereItWas() {
    // Before: the top line (row 2) has its foot 100 px from the bottom.
    val before = listOf(item(0, 0, 40), item(1, 40, 60), item(2, 100, 60))
    val top = topRow(before, edge = 150)!!
    // After: the minute rules are gone, the rows under it shorter, so it slid down by 30 px.
    val after = listOf(item(0, 0, 30), item(1, 30, 40), item(2, 70, 40))
    val scroll = keepFoot(after, top.key, top.offset)!!
    // A list laid out from the bottom scrolled by a positive amount moves its rows down.
    assertEquals(-30f, scroll)
    assertEquals(top.offset, after.first { it.index == top.index }.offset - scroll.toInt())
    // Found by its key, not its place: a row that came under it (the live row) moves every index.
    val shifted = listOf(item(0, 0, 20, key = "tail"), item(1, 20, 30, key = 0), item(2, 50, 40, key = 1), item(3, 90, 40, key = 2))
    assertEquals(-10f, keepFoot(shifted, top.key, top.offset))
    // Not laid out: nothing to scroll by yet.
    assertNull(keepFoot(after, 9, 100))
  }

  @Test
  fun aLogWithNoTimeYetIsUndecidedThenDecidedFromItsNewestLines() {
    // The pane before its lines: nothing read, so the first lines decide, not an empty log.
    assertNull(SparseTime.way(emptyList(), top = null, current = null))
    assertNull(SparseTime.way(List(5) { LogLine(null, "x") }, top = null, current = null))
    assertEquals(true, SparseTime.way(log(perMinute = 1, minutes = 40), top = null, current = null))
    assertEquals(false, SparseTime.way(log(perMinute = 5, minutes = 40), top = null, current = null))
  }

  @Test
  fun aDecidedLogKeepsItsWayWithinTheBand() {
    val between = (0 until 60).flatMap { m -> (0 until 2 + m % 2).map { s -> LogLine("04:%02d:%02d".format(m, s), "x") } }
    assertEquals(true, SparseTime.way(between, top = null, current = true))
    assertEquals(false, SparseTime.way(between, top = null, current = false))
    // Undecided, it reads as busy: under 2 a minute is what makes a log sparse.
    assertEquals(false, SparseTime.way(between, top = null, current = null))
  }

  @Test
  fun scrolledToABusyPartASparseLogShowsSeconds() {
    val boot = List(200) { LogLine("04:00:%02d".format(it % 60), "boot $it") }
    val log = boot + log(perMinute = 1, minutes = 60).map { it.copy(time = "05:" + it.time!!.substring(3)) }
    // Opened at its newest lines: sparse. Read from the burst once scrolled there: seconds and rules.
    assertEquals(true, SparseTime.way(log, top = null, current = null))
    assertEquals(false, SparseTime.way(log, top = 10, current = true))
    // Scrolled there before any decision: read from the newest lines first, then where the reader is.
    assertEquals(false, SparseTime.way(log, top = 10, current = null))
  }
}
