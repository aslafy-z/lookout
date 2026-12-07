package casa.nerds.lookout.ui.logs

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The lines of a log as text, for a copy or a file. */
object LogExport {
  private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

  /** Characters a file name keeps; the others (an IPv6 colon, a slash) become `_`. */
  private val UNSAFE = Regex("[^A-Za-z0-9._-]")

  /**
   * [lines] oldest first, as a terminal would print them: the time as shown, the pod when
   * [tagged] (lines of several pods merged), the level of a structured line, the message and its fields.
   */
  fun text(lines: List<LogLine>, tagged: Boolean): String =
    lines.joinToString("\n") { l -> listOfNotNull(l.time, l.source?.takeIf { tagged }, l.level?.uppercase(), l.fullText).joinToString(" ") }

  /** [text] as a file, which ends with a newline. */
  fun file(lines: List<LogLine>, tagged: Boolean): String = if (lines.isEmpty()) "" else text(lines, tagged) + "\n"

  /** `<pod>-<container>-<yyyyMMdd-HHmmss>.log` from the [parts] there are, at [at] on the clock of [zone]. */
  fun fileName(parts: List<String?>, at: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
    val named = parts.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty)?.replace(UNSAFE, "_") }.ifEmpty { listOf("log") }
    return (named + STAMP.format(at.atZone(zone))).joinToString("-") + ".log"
  }
}
