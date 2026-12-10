package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.talos.Grpc
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.text.en
import casa.nerds.lookout.ui.components.dayOf
import dev.talos.api.common.Common
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where lines that show their full time are told their day: a rule where it changes, each line at `HH:mm:ss`. */
class DayRuleTest {
  private val zone = ZoneOffset.UTC
  private val today = LocalDate.of(2026, 12, 10)
  private val full = LineFrame(7f, 52, full = true, timeChars = 8)
  private val seconds = LineFrame(7f, 52, full = false, timeChars = 3)

  private fun looks(lines: List<LogLine>) = LineLooks.of(lines, "", null, zone = zone)

  /** The rules drawn over [lines] in a full-time frame: the line's text and its day, where one goes. */
  private fun rules(lines: List<LogLine>, frame: LineFrame = full): List<Pair<String, LocalDate>> =
    lines.zip(looks(lines)).filter { (_, look) -> dayRuled(frame, look, today) }.map { (line, look) -> line.text to look.day!! }

  @Test
  fun theDayIsNamedInWords() {
    fun day(d: LocalDate) = dayOf(d, today, Locale.ENGLISH).en()
    assertEquals("today", day(today))
    assertEquals("yesterday", day(today.minusDays(1)))
    // Thursday 10 December 2026: six days back is the last that a weekday names.
    assertEquals("Fri", day(today.minusDays(6)))
    assertEquals("3 Dec", day(today.minusDays(7)))
    assertEquals("1 Jan", day(LocalDate.of(2026, 1, 1)))
    assertEquals("31 Dec 2025", day(LocalDate.of(2025, 12, 31)))
    // A day ahead of today (a clock that drifts) is told by its date.
    assertEquals("11 Dec", day(today.plusDays(1)))
  }

  @Test
  fun aPodLogOverDaysHasARuleWhereTheDayChangesAndEachLineAtItsClock() = runBlocking {
    val server = FakeServer()
    server.dispatcher = {
      MockResponse.Builder()
        .body(
          """
          2026-12-08T22:10:04Z eth0: renamed from tmp0cf29
          2026-12-08T23:59:58Z eth0: link up
          2026-12-09T04:14:44Z eth0: renamed from tmp1ab02
          2026-12-10T08:00:01Z eth0: link up
          2026-12-10T09:30:00Z eth0: renamed from tmp77c10
          """.trimIndent() + "\n"
        )
        .build()
    }
    val kube = KubeClient(server.url("").toString().trimEnd('/'), server.client)
    val lines = kube.logs("kube-system", "cni-1", "app", previous = false, tailLines = 100).lines().filter { it.isNotBlank() }.map { LogLine.parse(it, zone = zone, today = today) }
    // A line of another day carries its day, but the column keeps the clock: eight characters.
    assertEquals("12-08 22:10:04", lines[0].time)
    assertEquals(8, timeChars(lines))
    assertEquals("22:10:04", full.time(lines[0]))
    assertEquals("09:30:00", full.time(lines[4]))
    // A rule over the first line of each day: Tuesday, yesterday, today.
    assertEquals(
      listOf("eth0: renamed from tmp0cf29" to today.minusDays(2), "eth0: renamed from tmp1ab02" to today.minusDays(1), "eth0: link up" to today),
      rules(lines),
    )
    // Lines that show their second keep the minute rules, and no day rule.
    assertTrue(rules(lines, seconds).isEmpty())
  }

  @Test
  fun aTalosKernelLogOverDaysHasTheSameRules() = runBlocking {
    val server = FakeServer("https://talos.test")
    val dmesg = "kern:    info: [2026-12-09T13:17:38.04Z]: eth0: renamed from tmp0cf29\nkern:    info: [2026-12-10T04:14:44.1Z]: eth0: renamed from tmp1ab02\n"
    server.dispatcher = { MockResponse.Builder().addHeader("Content-Type", "application/grpc").addHeader("grpc-status", "0").body(Buffer().write(Grpc.frame(data(dmesg)))).build() }
    val lines = TalosClient(Grpc("https://talos.test", server.client)).dmesg("10.5.0.2").map { LogLine.parseDmesg(it, zone = zone, today = today) }
    assertEquals(listOf("13:17:38", "04:14:44"), lines.map { full.time(it) })
    assertEquals(listOf(today.minusDays(1), today), rules(lines).map { it.second })
  }

  @Test
  fun aLogOfTodayAloneHasNoDayRule() {
    val lines = listOf(LogLine.parse("2026-12-10T08:00:01Z a", zone = zone, today = today), LogLine.parse("2026-12-10T09:00:01Z b", zone = zone, today = today))
    assertTrue(rules(lines).isEmpty())
    // A line without an instant (a Talos service's clock) is today's.
    assertTrue(rules(listOf(LogLine("08:14:03", "a"))).isEmpty())
    assertEquals(listOf(true, false), looks(lines).map { it.day != null })
  }

  @Test
  fun aLogFollowedPastMidnightGetsItsDayRuleFromTheInstants() {
    // Parsed the day before: neither line's time carries a day, yet they are of two days.
    val before = today.minusDays(1)
    val late = LogLine.parse("2026-12-09T23:59:58Z late", zone = zone, today = before)
    val early = LogLine.parse("2026-12-10T00:00:05Z early", zone = zone, today = today)
    assertEquals(listOf("23:59:58", "00:00:05"), listOf(late.time, early.time))
    assertEquals(listOf("late" to before, "early" to today), rules(listOf(late, early)))
  }

  @Test
  fun aLineWithoutAnInstantHasNoDayAndBreaksNone() {
    val old = LogLine.parse("2026-12-09T23:00:00Z a", zone = zone, today = today)
    val l = looks(listOf(old, LogLine("23:00:01", "service clock"), LogLine.parse("2026-12-09T23:00:02Z b", zone = zone, today = today)))
    assertEquals(listOf(today.minusDays(1), null, null), l.map { it.day })
  }

  @Test
  fun aMarkerStartsItsDayAsALineDoes() {
    val old = LogLine.parse("2026-12-09T23:00:00Z a", zone = zone, today = today)
    val marker = LogMarker.line("p", LogMarker.Joined, java.time.Instant.parse("2026-12-10T00:00:05Z")).copy(time = "00:00:05")
    val l = looks(listOf(old, marker))
    assertEquals(today.minusDays(1), l[0].day)
    assertEquals(today, l[1].day)
    assertNull(looks(listOf(LogLine(null, "no time"))).single().day)
  }

  @Test
  fun thePinnedRuleNamesTheDayOfTheTopLineOnlyWhenItIsNotToday() {
    val old = LogLine.parse("2026-12-09T23:00:00Z a", zone = zone, today = today)
    val now = LogLine.parse("2026-12-10T08:00:00Z b", zone = zone, today = today)
    assertEquals(today.minusDays(1), pinnedDay(old, zone, today))
    assertNull(pinnedDay(now, zone, today))
    assertNull(pinnedDay(LogLine("08:14:03", "c"), zone, today))
  }

  @Test
  fun theFullTimeColumnIsTheClock() {
    assertEquals(0, timeChars(emptyList()))
    assertEquals(8, timeChars(listOf(LogLine("04:30:28", "a"), LogLine("12-08 23:59:01", "b"))))
    assertEquals("23:59:01", full.time(LogLine("12-08 23:59:01", "b")))
    assertFalse(dayRuled(seconds, LineLook(day = today.minusDays(1)), today))
  }

  private fun data(text: String): ByteArray = Common.Data.newBuilder().setBytes(com.google.protobuf.ByteString.copyFromUtf8(text)).build().toByteArray()
}
