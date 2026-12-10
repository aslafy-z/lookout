package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.lazy.LazyListItemInfo
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.components.dayOf
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Whether a log's lines are sparse, so every line shows its full time and no minute rule: a
 * rule over nearly every line (a kernel log, a quiet service) would spend two rows on each.
 *
 * The lines are read by how many share a minute, what the rules cost: a log goes sparse under
 * [ENTER] lines a minute (a rule over more than a third of the rows) and stays so until [LEAVE]
 * (a quarter), so a log near the threshold keeps one way as lines come and as it scrolls. The
 * lines read are [LINES] from the top one in view, or the newest when the log is at its newest
 * line: a switch keeps the top line in place, so the lines read stay the same after it and it
 * cannot call for the other way.
 */
internal object SparseTime {
  /** About a screen of lines on a device held upright. */
  const val LINES = 30

  /** Under this many lines a minute, a log goes sparse. */
  const val ENTER = 2

  /** From this many lines a minute, a sparse log shows seconds and rules again. */
  const val LEAVE = 3

  /** The lines read of a log of [size] lines: [LINES] from [top], the index of the top line in view, or the newest ones without it, or near the newest line. */
  fun window(size: Int, top: Int?): IntRange {
    val from = minOf(top ?: size, size - LINES).coerceAtLeast(0)
    return from until minOf(from + LINES, size)
  }

  /** Whether [window] of [lines] is sparse, given whether the log [was]: a window with no time leaves it as it was. */
  fun sparse(lines: List<LogLine>, window: IntRange, was: Boolean): Boolean {
    var timed = 0
    var minutes = 0
    var last: String? = null
    for (i in window) {
      val time = lines[i].time ?: continue
      timed++
      val minute = LineLooks.minuteOf(time)
      if (minute != last) minutes++
      last = minute
    }
    if (timed == 0) return was
    return timed < (if (was) LEAVE else ENTER) * minutes
  }

  /**
   * How [lines] show, given how they showed ([current], null before a log is decided), with [top]
   * the index of the top line in view, null at the newest line: an undecided log is read from its
   * newest lines first. Null while those hold no time, so a pane with no line yet decides nothing.
   */
  fun way(lines: List<LogLine>, top: Int?, current: Boolean?): Boolean? {
    val now = current ?: window(lines.size, top = null).takeIf { w -> w.any { lines[it].time != null } }?.let { sparse(lines, it, was = false) } ?: return null
    return sparse(lines, window(lines.size, top), was = now)
  }
}

/**
 * Whether a line shows under a rule of its day: where lines show their full time, the first line
 * of each day, and the first line of the log when its day is not [today].
 */
internal fun dayRuled(frame: LineFrame, look: LineLook, today: LocalDate): Boolean = frame.full && frame.timeChars > 0 && namesDay(look, today)

/** The day the pinned rule names over lines that show their full time: the top [line]'s, when it is not [today]. */
internal fun pinnedDay(line: LogLine, zone: ZoneId, today: LocalDate): LocalDate? = line.instant?.atZone(zone)?.toLocalDate()?.takeIf { it != today }

/** Whether [line] shows under a rule of its minute: the first line of it, or of its day, where lines show their second. */
internal fun ruled(frame: LineFrame, look: LineLook, line: LogLine): Boolean = !frame.full && look.newMinute && line.time != null && frame.timeChars > 0

/** Whether [line] shows the name of its source: the first line of its run, or under a rule of its minute or its day, which starts one. */
internal fun namesItsSource(frame: LineFrame, look: LineLook, line: LogLine, today: LocalDate): Boolean = look.runStart || ruled(frame, look, line) || dayRuled(frame, look, today)

/**
 * The source the pinned rule names over [line], the top line: its [label] while the line does not
 * show it itself, inside a run scrolled past its first line. Null with one source, or where every
 * line starts its own run (sources interleaved).
 */
internal fun pinnedSource(frame: LineFrame, look: LineLook, line: LogLine, today: LocalDate, label: String?): String? = label?.takeIf { !namesItsSource(frame, look, line, today) }

/**
 * The row read at the top of a list laid out from the bottom: the oldest whose foot is at most
 * [edge] from the bottom (an item's offset), among the rows [counts] by key.
 */
internal fun topRow(items: List<LazyListItemInfo>, edge: Int, counts: (Any) -> Boolean = { true }): LazyListItemInfo? = items.lastOrNull { it.offset <= edge && counts(it.key) }

/**
 * How far to scroll a list laid out from the bottom so the row of [key] has its foot [foot] from
 * the bottom again: a positive scroll moves its rows down. Null while that row is not laid out.
 */
internal fun keepFoot(items: List<LazyListItemInfo>, key: Any, foot: Int): Float? = items.firstOrNull { it.key == key }?.let { (it.offset - foot).toFloat() }

/**
 * The words of the minute rule over a line that shows its second, at [time]: its minute,
 * `08:14`, after its day where the day changes as [dayRuled] marks it (the first line of each
 * day, and the first of the log when not [today]): `yesterday 23:58`, `today 00:00`, `Tue 08:14`.
 * The rule over the next minute of that day says `08:15` alone, so a log over days spends no row
 * more than one of a day.
 */
internal fun minuteRule(look: LineLook, time: String, today: LocalDate, locale: Locale = Locale.getDefault()): Txt {
  val minute = raw(LineLooks.minuteOf(clockPart(time)))
  return if (namesDay(look, today)) Txt.Join(listOf(dayOf(look.day!!, today, locale), minute), " ") else minute
}

/** What the pinned rule names over [line], the top one, where lines show their second: its minute, after its day when that is not [today]. */
internal fun pinnedMinute(line: LogLine, zone: ZoneId, today: LocalDate, locale: Locale = Locale.getDefault()): Txt? {
  val minute = raw(LineLooks.minuteOf(clockPart(line.time ?: return null)))
  return pinnedDay(line, zone, today)?.let { Txt.Join(listOf(dayOf(it, today, locale), minute), " ") } ?: minute
}

/** Whether a rule over the line of [look] names its day: the first line of each day, and the first of the log when its day is not [today]. */
private fun namesDay(look: LineLook, today: LocalDate): Boolean = look.day != null && (!look.firstDay || look.day != today)
