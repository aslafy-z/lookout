package casa.nerds.lookout.ui.logs

import org.junit.Assert.assertEquals
import org.junit.Test

class LogLineTest {

  @Test
  fun parsesTheTimestampTheApiAdds() {
    val l = LogLine.parse("2026-12-04T17:46:54.271705141Z started", "web-1")
    assertEquals("17:46:54", l.time)
    assertEquals("started", l.text)
    assertEquals("web-1", l.source)
  }

  @Test
  fun mergesPodsByTimeIncludingTrimmedNanoseconds() {
    val a = listOf(LogLine.parse("2026-12-04T10:00:05.1Z a1", "a"), LogLine.parse("2026-12-04T10:00:07Z a2", "a"))
    val b = listOf(LogLine.parse("2026-12-04T10:00:05.12Z b1", "b"), LogLine.parse("2026-12-04T10:00:06Z b2", "b"))
    assertEquals(listOf("a1", "b1", "b2", "a2"), LogLine.merge(listOf(a, b)).map { it.text })
  }

  @Test
  fun untimedLinesStayAfterTheirPredecessor() {
    val a = listOf(LogLine.parse("2026-12-04T10:00:05Z panic", "a"), LogLine.parse("  at main.go:12", "a"))
    val b = listOf(LogLine.parse("2026-12-04T10:00:06Z later", "b"))
    assertEquals(listOf("panic", "  at main.go:12", "later"), LogLine.merge(listOf(a, b)).map { it.text })
  }

  @Test
  fun aLateLineSlotsInByTime() {
    val lines = listOf(LogLine.parse("2026-12-04T10:00:05Z a1", "a"), LogLine.parse("2026-12-04T10:00:08Z a2", "a"))
    val after = LogLine.insert(lines, LogLine.parse("2026-12-04T10:00:06Z b1", "b"))
    assertEquals(listOf("a1", "b1", "a2"), after.map { it.text })
    assertEquals(listOf("a1", "a2", "b2"), LogLine.insert(lines, LogLine.parse("2026-12-04T10:00:09Z b2", "b")).map { it.text })
  }
}
