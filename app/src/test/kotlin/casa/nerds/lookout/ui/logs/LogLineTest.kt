package casa.nerds.lookout.ui.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.util.TimeZone
import org.junit.Before
import org.junit.Test

class LogLineTest {

  // The expected clocks below are UTC; the phone shows its own zone.
  @Before fun utc() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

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

  @Test
  fun readsKernelMessagesWithTheirLevel() {
    val l = LogLine.parseDmesg("kern:     err: [2026-12-04T10:00:05.123456Z]: ata1: COMRESET failed")
    assertEquals("10:00:05", l.time)
    assertEquals("kern.err  ata1: COMRESET failed", l.text)
    assertTrue(l.isError)
    assertEquals(false, LogLine.parseDmesg("kern:    info: [2026-12-04T10:00:05Z]: eth0 up").isError)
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

  @Test
  fun showsThePhonesTimeZone() {
    TimeZone.setDefault(TimeZone.getTimeZone("Europe/Paris"))
    assertEquals("23:05:47", LogLine.parse("2026-12-04T22:05:47.159Z hello").time)
  }
}
