package casa.nerds.lookout.ui.logs

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class LogExportTest {
  @Test
  fun writesEachLineWithItsTimeAsShown() {
    val lines = listOf(LogLine("10:00:00", "started"), LogLine(null, "no time"), LogLine("12-03 09:15:02", "older day"))
    assertEquals("10:00:00 started\nno time\n12-03 09:15:02 older day", LogExport.text(lines, tagged = false))
  }

  @Test
  fun keepsThePodTagOfMergedLines() {
    val lines = listOf(LogLine("10:00:00", "a", source = "web-7d9f-abcde"), LogLine("10:00:01", "b", source = "web-7d9f-fghij"))
    assertEquals("10:00:00 web-7d9f-abcde a\n10:00:01 web-7d9f-fghij b", LogExport.text(lines, tagged = true))
  }

  @Test
  fun keepsTheContainerOfLinesOfSeveralContainers() {
    val lines = listOf(LogLine("10:00:00", "a", source = "web-7d9f-abcde", container = "app"), LogLine("10:00:01", "b", source = "web-7d9f-abcde", container = "istio-proxy"))
    assertEquals("10:00:00 web-7d9f-abcde/app a\n10:00:01 web-7d9f-abcde/istio-proxy b", LogExport.text(lines, tagged = true, containers = true))
    // A pod's own log names the container alone.
    assertEquals("10:00:00 app a", LogExport.text(lines.take(1), tagged = false, containers = true))
  }

  @Test
  fun leavesOutATagTheScreenDoesNotShow() {
    val lines = listOf(LogLine("10:00:00", "a", source = "web-7d9f-abcde"))
    assertEquals("10:00:00 a", LogExport.text(lines, tagged = false))
  }

  @Test
  fun writesAStructuredLineWithItsLevelAndFields() {
    val line = LogLine("10:00:00", "lost leader", level = "error", fields = listOf("member" to "polaris"))
    assertEquals("10:00:00 ERROR lost leader member=polaris", LogExport.text(listOf(line), tagged = false))
  }

  @Test
  fun aFileEndsWithANewline() {
    assertEquals("10:00:00 a\n", LogExport.file(listOf(LogLine("10:00:00", "a")), tagged = false))
    assertEquals("", LogExport.file(emptyList(), tagged = false))
  }

  @Test
  fun namesTheFileAfterPodContainerAndTime() {
    val at = Instant.parse("2026-12-07T13:04:05Z")
    assertEquals("web-7d9f-abcde-nginx-20261207-140405.log", LogExport.fileName(listOf("web-7d9f-abcde", "nginx"), at, ZoneId.of("Europe/Paris")))
  }

  @Test
  fun leavesOutMissingPartsAndCleansTheRest() {
    val at = Instant.parse("2026-12-07T13:04:05Z")
    assertEquals("cp-1-20261207-130405.log", LogExport.fileName(listOf("cp-1", null, " "), at, ZoneId.of("UTC")))
    assertEquals("fd00__1-kubelet-20261207-130405.log", LogExport.fileName(listOf("fd00::1", "kubelet"), at, ZoneId.of("UTC")))
    assertEquals("log-20261207-130405.log", LogExport.fileName(emptyList(), at, ZoneId.of("UTC")))
  }
}
