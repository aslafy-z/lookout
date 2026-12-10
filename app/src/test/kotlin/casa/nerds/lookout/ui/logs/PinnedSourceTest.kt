package casa.nerds.lookout.ui.logs

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the rule pinned over a log's lines names the source of the top line: only while that line does not name it itself. */
class PinnedSourceTest {
  private val zone = ZoneOffset.UTC
  private val today = LocalDate.of(2026, 12, 10)
  private val seconds = LineFrame(7f, 52, full = false, timeChars = 3)
  private val full = LineFrame(7f, 80, full = true, timeChars = 8)

  private fun line(source: String, second: Int, minute: Int = 49) =
    LogLine("14:%02d:%02d".format(minute, second), "tick $second", Instant.parse("2026-12-10T14:%02d:%02dZ".format(minute, second)), source = source, container = "app")

  /** What the pinned rule names over each of [lines] as the top line, with a source per line when [several]. */
  private fun pinned(lines: List<LogLine>, frame: LineFrame = seconds, several: Boolean = true): List<String?> {
    val label: (LogLine) -> String? = { if (several) it.source else null }
    val looks = LineLooks.of(lines, "", runKey = if (several) label else null, zone = zone)
    return lines.zip(looks).map { (line, look) -> pinnedSource(frame, look, line, today, label(line)) }
  }

  @Test
  fun interleavedSourcesNameNoSourceInThePinnedRule() {
    // Two pods of a Deployment, a tick a second each: every line starts its own run and shows its name.
    val lines = (0 until 10).map { line(if (it % 2 == 0) "fh2fg" else "pvcq4", it) }
    assertEquals(List(10) { null }, pinned(lines))
    assertEquals(List(10) { null }, pinned(lines, full))
  }

  @Test
  fun aLongRunScrolledIntoItsMiddleNamesItsSource() {
    // A burst of 30 lines of one pod after a line of another: its name is on the burst's first line only.
    val lines = listOf(line("fh2fg", 0)) + (1..30).map { line("pvcq4", it) }
    val names = pinned(lines)
    assertNull(names[1])
    assertEquals(List(29) { "pvcq4" }, names.drop(2))
    assertEquals("pvcq4", pinned(lines, full)[15])
  }

  @Test
  fun theStartOfARunNamesNoSource() {
    val lines = listOf(line("fh2fg", 58), line("fh2fg", 59), line("pvcq4", 59), line("pvcq4", 0, minute = 50), line("pvcq4", 1, minute = 50))
    // The first line, a new source, and the first line of a minute (its rule starts a run on a phone) show their name.
    assertEquals(listOf(null, "fh2fg", null, null, "pvcq4"), pinned(lines))
    // With the full time there is no minute rule: the run goes on over the minute.
    assertEquals(listOf(null, "fh2fg", null, "pvcq4", "pvcq4"), pinned(lines, full))
  }

  @Test
  fun aDayRuleStartsARunWithTheFullTime() {
    fun at(day: Int, clock: String, source: String = "pvcq4") = Instant.parse("2026-12-%02dT%sZ".format(day, clock)).let { LogLine(clock, clock, it, source = source, container = "app") }
    // A log that starts yesterday: its first line is under a day rule, then again at midnight.
    val lines = listOf(at(9, "23:59:58", "fh2fg"), at(9, "23:59:58"), at(9, "23:59:59"), at(10, "00:00:00"), at(10, "00:00:01"))
    assertEquals(listOf(null, null, "pvcq4", null, "pvcq4"), pinned(lines, full))
  }

  @Test
  fun aMarkerEndsARun() {
    val joined = LogMarker.line("pvcq4", LogMarker.Joined, Instant.parse("2026-12-10T14:49:02Z")).copy(time = "14:49:02")
    val lines = listOf(line("pvcq4", 0), line("pvcq4", 1), joined, line("pvcq4", 3), line("pvcq4", 4))
    // A marker shows no name, and the line after it starts a run again.
    assertEquals(listOf(null, "pvcq4", null, null, "pvcq4"), pinned(lines))
  }

  @Test
  fun oneSourceNamesNone() {
    val lines = (0 until 30).map { line("pvcq4", it) }
    assertEquals(List(30) { null }, pinned(lines, several = false))
  }
}
