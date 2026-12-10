package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.text.en
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where lines show their second: the minute rules of a busy log that spans days, in the app's day words. */
class MinuteRuleTest {
  private val zone = ZoneOffset.UTC
  private val today = LocalDate.of(2026, 12, 10)
  private val seconds = LineFrame(7f, 52, full = false, timeChars = 3)

  private fun parse(at: String, text: String, on: LocalDate = today) = LogLine.parse("$at $text", zone = zone, today = on)

  /** The rules drawn over [lines]: the text of the line under each and what the rule says. */
  private fun rules(lines: List<LogLine>): List<Pair<String, String>> =
    lines.zip(LineLooks.of(lines, "", null, zone = zone)).filter { (line, look) -> ruled(seconds, look, line) }.map { (line, look) -> line.text to minuteRule(look, line.time!!, today, Locale.ENGLISH).en() }

  @Test
  fun aBusyLogOverTwoDaysNamesTheDayInTheRuleWhereItChanges() {
    val lines =
      listOf(
        parse("2026-12-09T23:58:01Z", "a"),
        parse("2026-12-09T23:58:30Z", "b"),
        parse("2026-12-09T23:59:10Z", "c"),
        parse("2026-12-10T00:00:05Z", "d"),
        parse("2026-12-10T00:00:40Z", "e"),
        parse("2026-12-10T00:01:02Z", "f"),
      )
    // One rule a minute, as before: the first of each day says it, the others say the minute alone.
    assertEquals(listOf("a" to "yesterday 23:58", "c" to "23:59", "d" to "today 00:00", "f" to "00:01"), rules(lines))
    // The column keeps the second.
    assertEquals(":01", seconds.time(lines[0]))
  }

  @Test
  fun aLogOfTodayHasPlainMinutes() {
    val lines = listOf(parse("2026-12-10T08:14:03Z", "a"), parse("2026-12-10T08:14:40Z", "b"), parse("2026-12-10T08:15:01Z", "c"))
    assertEquals(listOf("a" to "08:14", "c" to "08:15"), rules(lines))
  }

  @Test
  fun daysWithinTheWeekAndBeforeItAreNamedAsElsewhere() {
    val lines = listOf(parse("2026-11-30T10:00:00Z", "a"), parse("2026-12-07T23:59:59Z", "b"), parse("2026-12-08T00:00:01Z", "c"), parse("2026-12-08T00:00:30Z", "d"))
    assertEquals(listOf("a" to "30 Nov 10:00", "b" to "Mon 23:59", "c" to "Tue 00:00"), rules(lines))
  }

  @Test
  fun aLogFollowedPastMidnightGetsItsRuleEvenAtTheSameClockMinute() {
    // Each line was split on its own day, so neither carries one in its time: "08:14:03", then "08:14:05" a day later.
    val lines = listOf(parse("2026-12-09T08:14:03Z", "a", on = today.minusDays(1)), parse("2026-12-10T08:14:05Z", "b"))
    assertEquals(listOf("a" to "yesterday 08:14", "b" to "today 08:14"), rules(lines))
  }

  @Test
  fun thePinnedRuleNamesTheTopLinesDayWhenItIsNotToday() {
    assertEquals("yesterday 23:59", pinnedMinute(parse("2026-12-09T23:59:10Z", "c"), zone, today, Locale.ENGLISH)?.en())
    assertEquals("00:01", pinnedMinute(parse("2026-12-10T00:01:02Z", "f"), zone, today, Locale.ENGLISH)?.en())
    // A Talos service's clock has no day.
    assertEquals("08:14", pinnedMinute(LogLine("08:14:03", "x"), zone, today, Locale.ENGLISH)?.en())
  }
}
