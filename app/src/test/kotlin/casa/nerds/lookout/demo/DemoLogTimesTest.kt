package casa.nerds.lookout.demo

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class DemoLogTimesTest {
  private val by = Duration.ofDays(10).plusHours(1).plusMinutes(33).plusSeconds(15)

  @Test
  fun aLineReadsAsWrittenWhenTheStoreSaysItWas() {
    val lines =
      listOf(
        "2026-12-07T16:37:10.778555096Z [12/07/26 16:37:10] ERROR    Exception in ASGI application",
        "2026-12-07T16:30:52.957538294Z time=\"2026-12-07T16:30:52.000Z\" level=info built=\"2026-11-04T16:21:08Z\"",
        "2026-12-07T16:30:54.952703306Z I1207 16:30:54.000000       1 controller.go:284] \"starting\"",
        "2026-12-07T16:40:56.320535052Z [2026/12/07 16:40:56] [ info] [fluent bit] version=4.2.0",
        "2026-12-07T16:34:55.594193139Z key=\"home\" at 2026-12-07 16:34:55 ts=1765125430",
        "a continuation without a time: 12/07/26 16:37:10",
      )
    assertEquals(
      listOf(
        "2026-12-17T18:10:25.778555096Z [12/17/26 18:10:25] ERROR    Exception in ASGI application",
        // The line's own time moves; a build date a month before stays.
        "2026-12-17T18:04:07.957538294Z time=\"2026-12-17T18:04:07.000Z\" level=info built=\"2026-11-04T16:21:08Z\"",
        "2026-12-17T18:04:09.952703306Z I1217 18:04:09.000000       1 controller.go:284] \"starting\"",
        "2026-12-17T18:14:11.320535052Z [2026/12/17 18:14:11] [ info] [fluent bit] version=4.2.0",
        "2026-12-17T18:08:10.594193139Z key=\"home\" at 2026-12-17 18:08:10 ts=1765125430",
        // A line with no time of its own is left as it is.
        "a continuation without a time: 12/07/26 16:37:10",
      ),
      DemoData.shiftedLines(lines.joinToString("\n"), by).lines(),
    )
  }

  @Test
  fun aKlogStampOfTheYearBeforeStillMoves() {
    val at = Instant.parse("2027-01-01T00:00:01Z")
    assertEquals("I0101 00:00:05.000000 1 x", DemoData.printedShifted("I1231 23:59:59.000000 1 x", at, Duration.ofSeconds(6)))
  }
}
