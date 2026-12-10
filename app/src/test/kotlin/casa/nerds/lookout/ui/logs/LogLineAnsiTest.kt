package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.integrations.StoredLine
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A line's text is clean of escape codes wherever it is read; the codes only style it. */
class LogLineAnsiTest {
  private val e = "\u001b"
  private val day = LocalDate.of(2026, 12, 4)

  // The expected clocks below are UTC; the phone shows its own zone.
  @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

  private val colored = "$e[90m23:27:26$e[0m $e[32mINF$e[0m $e[1mapi/internal/run$e[0m $e[36mcomponent=$e[0mdiscovery"

  private fun runs(l: LogLine) = l.styles.map { l.text.substring(it.start, it.end) to it.style.fg }

  @Test
  fun aPodLineKeepsItsTimeAndLosesItsCodes() {
    val l = LogLine.parse("2026-12-04T17:46:54.271705141Z $colored", "web-1", ZoneOffset.UTC, day)
    assertEquals("17:46:54", l.time)
    assertEquals("23:27:26 INF api/internal/run component=discovery", l.text)
    assertEquals(listOf("23:27:26" to 8, "INF" to 2, "api/internal/run" to AnsiStyle.NONE, "component=" to 6), runs(l))
  }

  @Test
  fun anUntimedLineIsCleanToo() {
    val l = LogLine.parse(colored)
    assertEquals(null, l.time)
    assertEquals("23:27:26 INF api/internal/run component=discovery", l.text)
  }

  @Test
  fun aPlainLineHasNoStyles() {
    assertTrue(LogLine.parse("2026-12-04T17:46:54Z plain").styles.isEmpty())
  }

  @Test
  fun aTalosLineWithAColoredClockGetsItsTime() {
    val l = LogLine.parseService(colored)
    assertEquals("23:27:26", l.time)
    assertEquals("23:27:26", l.stamp)
    assertEquals("INF api/internal/run component=discovery", l.text)
    assertEquals("INF" to 2, runs(l).first())
  }

  @Test
  fun aColoredGoLogAndKlogLineGetTheirTime() {
    val go = LogLine.parseService("$e[90m2026/12/04 10:00:05.123$e[0m $e[31mfailed$e[0m to dial")
    assertEquals("10:00:05", go.time)
    assertEquals("2026/12/04 10:00:05.123", go.stamp)
    assertEquals("failed to dial", go.text)
    assertEquals(listOf("failed" to 1), runs(go))
    val klog = LogLine.parseService("$e[31mE1204 10:00:05.123456$e[0m       1 run.go:72] boom")
    assertEquals("10:00:05", klog.time)
    assertEquals("1204 10:00:05.123456", klog.stamp)
    assertEquals("run.go:72] boom", klog.text)
    assertTrue(klog.severe)
  }

  @Test
  fun aColoredRfc3339LineOfATalosServiceGetsItsTime() {
    val l = LogLine.parseService("$e[90m2026-12-04T10:00:05Z$e[0m ready")
    assertEquals(Instant.parse("2026-12-04T10:00:05Z"), l.instant)
    assertEquals("ready", l.text)
  }

  @Test
  fun aColoredKernelLineIsClean() {
    val l = LogLine.parseDmesg("kern:    err: [2026-12-04T10:00:05.1Z]: $e[31mI/O error$e[0m on sda", ZoneOffset.UTC, day)
    assertEquals("kern.err  I/O error on sda", l.text)
    assertEquals(listOf("I/O error" to 1), runs(l))
    assertTrue(l.severe)
  }

  @Test
  fun aStoredLineIsCleanWithItsFields() {
    val stored = StoredLine(Instant.parse("2026-12-04T10:00:05Z"), "$e[32mready$e[0m", "web-1", fields = listOf("level" to "$e[33mwarn$e[0m", "peer" to "$e[1mpolaris$e[0m"))
    val l = LogLine.stored(stored, tagged = false, zone = ZoneOffset.UTC, today = day)
    assertEquals("ready", l.text)
    assertEquals("warn", l.level)
    assertEquals(listOf("peer" to "polaris"), l.fields)
    assertEquals(listOf("ready" to 2), runs(l))
  }

  @Test
  fun aWordTheCodesTouchIsStillAnError() {
    // Raw, `[31merror` has no word boundary before "error".
    assertTrue(LogLine.parse("$e[31merror$e[0m: disk full").isError)
    assertFalse(LogLine.parse("$e[32mok$e[0m").isError)
  }

  @Test
  fun theFilterAndErrorsOnlyReadTheCleanText() {
    val lines = listOf(LogLine.parse(colored), LogLine.parse("$e[31mERROR$e[0m lost leader"), LogLine.parse("plain"))
    assertEquals(1, LogLine.filter(lines, "INF api/internal").size)
    assertEquals(1, LogLine.filter(lines, "^23:27:26 INF").size)
    assertEquals(0, LogLine.filter(lines, "\\[3").size)
    val view = LogReader().view(lines, filter = "", raw = false, errorsOnly = true)
    assertEquals(listOf("ERROR lost leader"), view.shown.map { it.text })
  }

  @Test
  fun aCopyHasNoCode() {
    val lines = listOf(LogLine.parse("2026-12-04T10:00:05Z $colored", zone = ZoneOffset.UTC, today = day))
    assertEquals("10:00:05 23:27:26 INF api/internal/run component=discovery", LogExport.text(lines, tagged = false))
  }

  @Test
  fun aStructuredLineWithCodesInItsMessageIsReadClean() {
    // JSON escapes the escape byte; once read, the message holds it.
    val l = StructuredLog.apply(LogLine(null, """{"level":"\u001b[31merror\u001b[0m","msg":"\u001b[1mlost\u001b[0m leader","peer":"\u001b[32mpolaris\u001b[0m"}"""))
    assertEquals("lost leader", l.text)
    assertEquals("error", l.level)
    assertEquals(listOf("peer" to "polaris"), l.fields)
    assertEquals(listOf(AnsiStyle(bold = true)), l.styles.map { it.style })
    assertTrue(l.severe)
  }

  @Test
  fun aJsonLineWithEscapedCodesReadFromThePodIsReadClean() {
    // zap's colored level encoder in a JSON encoder: the codes reach the phone escaped, as text.
    val wire = """2026-12-10T10:00:00Z {"level":"\u001b[31merror\u001b[0m","msg":"\u001b[1mlost\u001b[0m leader"}"""
    val read = LogLine.parse(wire)
    assertTrue(read.styles.isEmpty())
    val l = StructuredLog.apply(read)
    assertEquals("error", l.level)
    assertEquals("lost leader", l.text)
    assertTrue(l.isError)
  }

  @Test
  fun aStructuredLineDropsTheStylesOfTheLineAsWritten() {
    val l = StructuredLog.apply(LogLine.parse("$e[36mlevel=info$e[0m msg=started"))
    assertEquals("started", l.text)
    assertTrue(l.styles.isEmpty())
  }

  @Test
  fun aLineReplayedAfterAReconnectIsTheSameLine() {
    // A Talos service replays its last lines: they are matched on their clean text and the time written in them.
    val shown = listOf("$e[90m23:27:24$e[0m a", "$e[90m23:27:25$e[0m $e[32mb$e[0m", colored).map(LogLine::parseService)
    val resume = Resume(shown, timed = false)
    val replay = listOf("$e[90m23:27:24$e[0m a", "$e[90m23:27:25$e[0m $e[32mb$e[0m", colored, "$e[90m23:27:27$e[0m new").map(LogLine::parseService)
    val out = replay.flatMap { resume.take(it) } + resume.settle()
    assertEquals(listOf("new"), out.map { it.text })
    assertEquals(LogLine.parse(colored), LogLine.parse(colored))
  }

  @Test
  fun aStyledLineTakesTheThemesColors() {
    val c = casa.nerds.lookout.ui.theme.LightColors
    val l = LogLine.plain("$e[31mred$e[0m $e[2mdim$e[0m $e[1;44mbold$e[0m")
    val styled = styledText(l.text, l.styles, c, washes = true)
    assertEquals("red dim bold", styled.text)
    val spans = styled.spanStyles.associate { styled.text.substring(it.start, it.end) to it.item }
    assertEquals(c.ansi[1], spans.getValue("red").color)
    assertEquals(c.textTertiary, spans.getValue("dim").color)
    assertEquals(c.ansiWash[4], spans.getValue("bold").background)
    assertEquals(androidx.compose.ui.text.font.FontWeight.SemiBold, spans.getValue("bold").fontWeight)
    // An error line keeps its fill: no wash over it.
    val onError = styledText(l.text, l.styles, c, washes = false).spanStyles.single { it.start == 8 }.item
    assertEquals(androidx.compose.ui.graphics.Color.Unspecified, onError.background)
  }

  @Test
  fun aVeleroOrOtherPlainLogIsCleanToo() {
    assertEquals("ok", LogLine.plain("$e[32mok$e[0m").text)
  }
}
