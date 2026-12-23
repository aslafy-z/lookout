package casa.nerds.lookout.ui.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import java.time.Instant
import casa.nerds.lookout.integrations.StoredLine
import org.junit.Assert.assertTrue
import java.util.TimeZone
import org.junit.Before
import org.junit.Assert.assertFalse
import org.junit.Test

class LogLineTest {

  // The expected clocks below are UTC; the phone shows its own zone.
  @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

  @Test
  fun aZapLineWithoutTheApiTimestampKeepsItsStartAndItsTime() {
    val day = java.time.LocalDate.of(2026, 12, 4)
    // zap's console encoder: the time, the level, the logger and the message, a tab between each.
    val l = LogLine.parse("2026-12-04T10:00:05.123Z\tINFO\tcontroller\tstarted worker 3", zone = java.time.ZoneOffset.UTC, today = day)
    assertEquals("10:00:05", l.time)
    assertEquals(Instant.parse("2026-12-04T10:00:05.123Z"), l.instant)
    assertEquals("INFO\tcontroller\tstarted worker 3", l.text)
    // A line with no space at all, and zap's offset without a colon.
    val offset = LogLine.parse("2026-12-04T11:00:05.123+0100\tWARN\tcontroller\tslow", zone = java.time.ZoneOffset.UTC, today = day)
    assertEquals("10:00:05", offset.time)
    assertEquals(Instant.parse("2026-12-04T10:00:05.123Z"), offset.instant)
    assertEquals("WARN\tcontroller\tslow", offset.text)
    assertEquals(Instant.parse("2026-12-04T10:00:05.123Z"), LogLine.parse("2026-12-04T11:00:05.123+01:00\tINFO\tcontroller\tready").instant)
    // A Talos service log has no API timestamp.
    val service = LogLine.parseService("2026-12-04T10:00:05.123Z\tINFO\tcontroller\tstarted worker 3")
    assertEquals(Instant.parse("2026-12-04T10:00:05.123Z"), service.instant)
    assertEquals("INFO\tcontroller\tstarted worker 3", service.text)
  }

  @Test
  fun aZapLineReadApartTellsItsLevel() {
    val day = java.time.LocalDate.of(2026, 12, 4)
    val info = StructuredLog.apply(LogLine.parse("2026-12-04T10:00:05.123Z\tINFO\tcontroller\tstarted worker 3", zone = java.time.ZoneOffset.UTC, today = day))
    assertEquals("INFO", info.level)
    assertEquals("controller\tstarted worker 3", info.text)
    assertEquals(false, info.severe)
    val failed = StructuredLog.apply(LogLine.parse("2026-12-04T10:00:05.123Z\tDPANIC\tcontroller\tlost the lease", zone = java.time.ZoneOffset.UTC, today = day))
    assertEquals("DPANIC", failed.level)
    assertTrue(failed.severe)
    // After the API's timestamp, zap's own goes too: the time column has the API's.
    val api = LogLine.parse("2026-12-04T10:00:05.200000000Z 2026-12-04T10:00:05.123Z\tWARN\tcontroller\tslow", zone = java.time.ZoneOffset.UTC, today = day)
    assertEquals("2026-12-04T10:00:05.123Z\tWARN\tcontroller\tslow", api.text)
    assertEquals(Instant.parse("2026-12-04T10:00:05.200Z"), api.instant)
    val apart = StructuredLog.apply(api)
    assertEquals("WARN", apart.level)
    assertEquals("controller\tslow", apart.text)
    // The message keeps the colors it was written in.
    val e = "\u001b"
    val colored = StructuredLog.apply(LogLine.parse("2026-12-04T10:00:05.123Z\t$e[34mINFO$e[0m\tcontroller\t$e[32mready$e[0m", zone = java.time.ZoneOffset.UTC, today = day))
    assertEquals("controller\tready", colored.text)
    assertEquals(listOf(Triple(11, 16, 2)), colored.styles.map { Triple(it.start, it.end, it.style.fg) })
    // A tab in a plain line is no level.
    assertEquals("INFORMATION\tsomething", StructuredLog.apply(LogLine.parse("INFORMATION\tsomething")).text)
  }

  @Test
  fun parsesTheTimestampTheApiAdds() {
    val l = LogLine.parse("2026-12-04T17:46:54.271705141Z started", "web-1", java.time.ZoneOffset.UTC, java.time.LocalDate.of(2026, 12, 4))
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
    val after = LogLine.insertAll(lines, listOf(LogLine.parse("2026-12-04T10:00:06Z b1", "b")))
    assertEquals(listOf("a1", "b1", "a2"), after.map { it.text })
    assertEquals(listOf("a1", "a2", "b2"), LogLine.insertAll(lines, listOf(LogLine.parse("2026-12-04T10:00:09Z b2", "b"))).map { it.text })
  }

  @Test
  fun readsKernelMessagesWithTheirLevel() {
    val utc = java.time.ZoneOffset.UTC
    val l = LogLine.parseDmesg("kern:     err: [2026-12-04T10:00:05.123456Z]: ata1: COMRESET failed", utc, java.time.LocalDate.of(2026, 12, 4))
    assertEquals("10:00:05", l.time)
    assertEquals(java.time.Instant.parse("2026-12-04T10:00:05.123456Z"), l.instant)
    assertEquals("kern.err  ata1: COMRESET failed", l.text)
    assertTrue(l.isError)
    assertEquals(false, LogLine.parseDmesg("kern:    info: [2026-12-04T10:00:05Z]: eth0 up").isError)
  }

  @Test
  fun aKernelMessageOfAnotherDayCarriesItsDate() {
    val zone = java.time.ZoneId.of("Europe/Paris")
    val today = java.time.LocalDate.of(2026, 12, 6)
    fun time(stamp: String) = LogLine.parseDmesg("kern:    info: [$stamp]: eth0 up", zone, today).time
    assertEquals("12-02 11:00:05", time("2026-12-02T10:00:05.1Z"))
    assertEquals("09:15:00", time("2026-12-06T08:15:00Z"))
    // The evening before in UTC is already today in Paris.
    assertEquals("00:30:00", time("2026-12-05T23:30:00Z"))
    // A stamp that does not read keeps its time of day as written.
    assertEquals("10:00:05", time("2026-12-04T10:00:05"))
  }

  @Test
  fun readsTheFormatsTalosServicesWrite() {
    assertEquals("10:00:05" to "apid ready", LogLine.parseService("2026/12/04 10:00:05 apid ready").let { it.time to it.text })
    val klog = LogLine.parseService("E1204 10:00:05.123456    1234 kubelet.go:12] sync failed")
    assertEquals("10:00:05", klog.time)
    assertTrue(klog.isError)
    val json = LogLine.parseService("""{"level":"error","ts":"2026-12-04T10:00:05.1Z","msg":"lost leader"}""")
    assertEquals("10:00:05", json.time)
    assertTrue(json.isError)
    assertEquals(null, LogLine.parseService("plain text").time)
  }

  /** The short level words console loggers write: zerolog, logrus, zap, Python, Monolog, supervisord, java.util.logging, nginx. */
  @Test
  fun shortErrorLevelsMakeALineAnError() {
    val errors =
      listOf(
        "2026-12-04T10:00:05Z ERR failed to reach the store",
        "2026-12-04T10:00:05Z FTL cannot start",
        "2026-12-04T10:00:05Z PNC nil map",
        "ERRO[0042] failed to pull image",
        "FATA[0000] cannot read the config",
        "PANI[0000] nil map",
        // zap's console encoder, behind the time the API adds.
        "2026-12-04T10:00:06Z 2026-12-04T10:00:05.123Z\tDPANIC\tserver/run.go:12\tbad state",
        "CRITICAL:root:disk full",
        "2026-12-04 10:00:05,123 CRIT Supervisor is running as root",
        "[2026-12-04 10:00:05] production.EMERGENCY: database down",
        // zerolog's console writer colors its level by default.
        "\u001b[90m10:00AM\u001b[0m \u001b[31mERR\u001b[0m failed to reach the store",
        // java.util.logging writes its level at the start of the second line of a record.
        "SEVERE: connection lost",
        "2026/12/04 10:00:05 [emerg] 1#1: unknown directive \"foo\" in /etc/nginx/nginx.conf:3",
        "2026/12/04 10:00:05 [crit] 7#7: *1 open() failed",
        "2026/12/04 10:00:05 [alert] 1#1: worker process 7 exited on signal 9",
        "[Wed Dec 04 10:00:05.123456 2026] [ssl:emerg] [pid 7] AH02572: Failed to configure at least one certificate",
        "2026-12-04 10:00:05.123 [ERR] mon.a: health check failed",
      )
    for (raw in errors) assertTrue(raw, LogLine.parse(raw).isError)
    assertTrue(LogLine.parseService("10:00:05 ERR lost leader").isError)
    val fine =
      listOf(
        "2026-12-04T10:00:05Z INF ready",
        "2026-12-04T10:00:05Z WRN slow disk",
        "WARN[0001] slow disk",
        "INFO[0001] ready",
        // The short words are level words in capitals only: in a sentence they are other words.
        "the err field is empty",
        "a critical section was entered",
        "Errored jobs: 0",
        // A scanner's severity further in the line is a value, not the line's level.
        "Total: 3 (UNKNOWN: 0, LOW: 1, MEDIUM: 1, HIGH: 1, CRITICAL: 0)",
        "│ libssl3 │ CVE-2026-0001 │ CRITICAL │ fixed │ 3.0.13 │",
        "[notice] 1#1: start worker processes",
        "[Wed Dec 04 10:00:05.123456 2026] [mpm_event:notice] [pid 1] AH00489: resuming normal operations",
      )
    for (raw in fine) assertEquals(raw, false, LogLine.parse(raw).isError)
  }

  @Test
  fun shortErrorLevelsInAFieldMakeALineAnError() {
    for (level in listOf("ERR", "erro", "FTL", "fata", "pnc", "crit", "severe")) assertTrue(level, StructuredLog.apply(LogLine(null, "level=$level msg=\"sync failed\"")).isError)
    assertEquals(false, StructuredLog.apply(LogLine(null, "level=WRN msg=slow")).isError)
  }

  /** A JSON "ts" shorter than a clock (minutes only) keeps what it has instead of throwing. */
  @Test
  fun aShortJsonTsDoesNotThrow() {
    val line = LogLine.parseService("""{"ts":"2026-12-09T10:00Z","msg":"x"}""")
    assertEquals(null, line.instant)
  }

  @Test
  fun showsThePhonesTimeZone() {
    TimeZone.setDefault(TimeZone.getTimeZone("Europe/Paris"))
    assertEquals("23:05:47", LogLine.parse("2026-12-04T22:05:47.159Z hello", today = java.time.LocalDate.of(2026, 12, 4)).time)
  }

  @Test
  fun aLiveLineOfAnotherDayCarriesItsDate() {
    // A container quiet for days still sends its last lines: their time alone would read as today.
    val zone = java.time.ZoneId.of("Europe/Paris")
    val today = java.time.LocalDate.of(2026, 12, 6)
    fun time(stamp: String) = LogLine.parse("$stamp started", "web-1", zone, today).time
    assertEquals("11-20 17:48:49", time("2026-11-20T16:48:49Z"))
    assertEquals("09:15:00", time("2026-12-06T08:15:00Z"))
    // The evening before in UTC is already today in Paris.
    assertEquals("00:30:00", time("2026-12-05T23:30:00Z"))
  }

  @Test
  fun aStoredLineCarriesItsDayWhenItIsNotToday() {
    val zone = java.time.ZoneId.of("Europe/Paris")
    val today = java.time.LocalDate.of(2026, 12, 6)
    val stored = casa.nerds.lookout.integrations.StoredLine(java.time.Instant.parse("2026-12-06T01:38:26.063Z"), "handling current node", "kindnet-hx95s", "kindnet-cni")
    val line = LogLine.stored(stored, tagged = false, zone, today)
    assertEquals("02:38:26", line.time)
    assertEquals(null, line.source)
    assertEquals(stored.time, line.instant)
    // The evening before in UTC is the same day in Paris; two days back is not.
    assertEquals("00:30:00", LogLine.stored(stored.copy(time = java.time.Instant.parse("2026-12-05T23:30:00Z")), false, zone, today).time)
    assertEquals("12-04 13:00:00", LogLine.stored(stored.copy(time = java.time.Instant.parse("2026-12-04T12:00:00Z")), false, zone, today).time)
    assertEquals("kindnet-hx95s", LogLine.stored(stored, tagged = true, zone, today).source)
  }

  @Test
  fun aStoredLineKeepsTheFieldsItsCollectorReadApart() {
    val stored =
      casa.nerds.lookout.integrations.StoredLine(java.time.Instant.parse("2026-12-06T01:00:00Z"), "request failed", "web-1", "web", listOf("caller" to "http/server.go:71", "level" to "error", "ts" to "2026-12-06T01:00:00Z", "status" to "500"))
    val line = LogLine.stored(stored, tagged = false)
    assertEquals("request failed", line.text)
    assertEquals("error", line.level)
    assertEquals(listOf("caller" to "http/server.go:71", "status" to "500"), line.fields)
    assertEquals(true, line.isError)
    // Reading it apart again changes nothing: its text is the message alone.
    assertEquals(true, StructuredLog.apply(line) === line)
  }

  @Test
  fun theSameTextOfTwoContainersIsTwoLines() {
    val at = Instant.parse("2026-12-10T08:00:00Z")
    assertNotEquals(LogLine("08:00:00", "ready", at, container = "app"), LogLine("08:00:00", "ready", at, container = "proxy"))
    assertEquals("proxy", LogLine.parse("2026-12-10T08:00:00.1Z ready", container = "proxy").container)
  }

  @Test
  fun aStoredLineKeepsItsContainer() {
    val stored = StoredLine(Instant.parse("2026-12-10T08:00:00Z"), "ready", pod = "web-1", container = "app")
    assertEquals("app", LogLine.stored(stored, tagged = true).container)
  }

  @Test
  fun aFilterPastedFromALogFindsIt() {
    val lines = listOf("GET /api/v1?limit=50 200", "map[string]interface {}", "sync(web) done", "ok").map { LogLine(null, it) }
    for ((filter, at) in listOf("/api/v1?limit=50" to 0, "map[string]" to 1, "sync(web)" to 2)) {
      assertEquals(filter, listOf(lines[at]), LogLine.filter(lines, filter))
      assertEquals(filter, listOf(filter), Match(filter).all(lines[at].text).map { lines[at].text.substring(it) })
    }
    // It is still an expression when it is one.
    assertEquals(lines.take(1) + lines[2], LogLine.filter(lines, "^(GET|sync)"))
    assertEquals(listOf("a.c", "abc"), Match("a.c").all("a.c abc").map { "a.c abc".substring(it) })
  }

  @Test
  fun aProgressBarIsOneLineWithWhatATerminalLeaves() {
    val log = "2026-12-04T10:00:05Z 10%\r20%\r100%\n2026-12-04T10:00:06Z done\r\n\n"
    assertEquals(listOf("100%", "done"), LogLine.split(log).map { LogLine.parse(it).text })
    assertEquals(java.time.Instant.parse("2026-12-04T10:00:05Z"), LogLine.parse(LogLine.split(log).first()).instant)
    assertEquals("a line without a time", "b", LogLine.parse("a\rb").text)
    assertEquals("2026-12-04T10:00:06Z done\r", LogLine.written("2026-12-04T10:00:06Z done\r"))
  }

  @Test
  fun anOlderPageOfAHistoryMakesItsOwnLinesOnly() {
    fun stored(s: Long) = casa.nerds.lookout.integrations.StoredLine(java.time.Instant.ofEpochSecond(s), "line $s")
    val newest = listOf(stored(9), stored(8))
    val shown = olderOf(newest, 0, tagged = false)
    assertEquals(listOf("line 8", "line 9"), shown.map { it.text })
    assertEquals(listOf("line 6", "line 7"), olderOf(newest + listOf(stored(7), stored(6)), newest.size, tagged = false).map { it.text })
  }

  @Test
  fun aBangHidesTheLinesItMatches() {
    val lines = listOf("GET /healthz 200", "GET /cart 500", "ready!").map { LogLine("10:00:05", it) }
    fun kept(filter: String) = LogLine.filter(lines, filter).map { it.text }
    assertEquals(listOf("GET /cart 500", "ready!"), kept("!healthz"))
    assertEquals(listOf("ready!"), kept("! ^get"))
    assertEquals("being typed", 3, kept("!").size)
    assertEquals(listOf("ready!"), kept("\\!"))
    assertEquals("nothing to mark", emptyList<IntRange>(), LineLooks.of(lines, "!healthz", null)[1].matches)
  }

  @Test
  fun anExpressionThatDoesNotReadIsSaid() {
    assertTrue(Match("^(?!.*healthz)").unread)
    assertTrue(Match("map[string").unread)
    for (read in listOf("healthz", "map[string]", "a.c", "!^GET", "10.0.0.1")) assertFalse(read, Match(read).unread)
  }
}
