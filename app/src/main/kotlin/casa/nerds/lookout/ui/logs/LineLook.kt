package casa.nerds.lookout.ui.logs

import androidx.compose.ui.text.AnnotatedString
import casa.nerds.lookout.text.Expressions
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import kotlin.math.abs

/** How loud the level word of a line is drawn: debug and info recede, a warning is amber, an error red. */
enum class LevelTone {
  QUIET,
  WARN,
  ERROR,
}

/**
 * How one line of a log is drawn, worked out with the lines around it, off the main thread.
 *
 * What shows of its text is [lead] then the text from [from]: a leading timestamp that says the
 * line's time again is left out, and a klog header gives way to its level letter. Copy, Share,
 * Save and the filter read the line as written.
 */
data class LineLook(
  val from: Int = 0,
  val lead: String = "",
  /** Where the level word is in what shows, and how it is drawn. */
  val level: IntRange? = null,
  val tone: LevelTone? = null,
  /** The first line of a run of one source: after another source, a marker, or the first line. */
  val runStart: Boolean = true,
  /** The first line of its minute, or of its day: where a minute rule goes when lines show their second only. */
  val newMinute: Boolean = false,
  /** The day of the first line with an instant, and of the first line of each other day: where a day rule goes when lines show their full time. */
  val day: LocalDate? = null,
  /** The first line of the log with an instant: its day needs no rule when it is today. */
  val firstDay: Boolean = false,
  /** An error line, or a line its source wrote with one (a stack, a traceback): the bar is red. */
  val block: Boolean = false,
  /** The line of a block that names what was thrown (`AttributeError: …`), set in red. */
  val closing: Boolean = false,
  val error: Boolean = false,
  /** Where the filter matches in what shows, each match once, in order. */
  val matches: List<IntRange> = emptyList(),
) {
  /** Where the filter first matches in what shows. */
  val match: Int?
    get() = matches.firstOrNull()?.first

  /** What shows of [text], the text of its line. */
  fun shown(text: String): String = if (from == 0 && lead.isEmpty()) text else lead + text.substring(from)
}

/**
 * A text filter: what it matches is the text as typed, in any case, and what it says as a regular
 * expression when it is one. Text pasted from a log (`/api/v1?limit=50`, `map[string]`) is often
 * both, and as an expression means something else. A `!` in front hides what the rest matches
 * ([hides]); `\\!` starts with a `!` of the text.
 */
internal class Match(typed: String) {
  /** Whether the lines matched are the ones left out. */
  val hides: Boolean = typed.startsWith('!')
  private val filter = if (hides) typed.drop(1).trimStart() else typed
  private val plain = filter
  // Without a character an expression is made with, the two are one.
  private val regex = if (filter.none { it in META }) null else Expressions.of(filter, ignoreCase = true)

  /** Whether the filter is written as an expression the engine does not read (it looks around or back, or a bracket stays open): only its text is looked for. */
  val unread: Boolean
    get() = regex == null && filter.any { it in GROUPS }

  /** Whether a line of [text] shows under this filter. A lone `!` is a filter being typed: it hides nothing. */
  fun keeps(text: String): Boolean = if (!hides) matches(text) else filter.isBlank() || !matches(text)

  fun matches(text: String): Boolean = text.contains(plain, ignoreCase = true) || regex?.matcher(text)?.find() == true

  /** Where it first matches [text] from [from], or null. */
  fun first(text: String, from: Int = 0): Int? = listOfNotNull(text.indexOf(plain, from, ignoreCase = true).takeIf { it >= 0 }, regex?.matcher(text)?.takeIf { it.find(from) }?.start()).minOrNull()

  /** Every match in [text] that holds a character, in order and none over another, at most [MAX_MARKS]. */
  fun all(text: String): List<IntRange> {
    val typed = buildList {
      var at = text.indexOf(plain, 0, ignoreCase = true)
      while (at >= 0 && size < MAX_MARKS) {
        add(at until at + plain.length)
        at = text.indexOf(plain, at + plain.length, ignoreCase = true)
      }
    }
    val matcher = regex?.matcher(text) ?: return typed
    val said = generateSequence { if (matcher.find()) matcher.start() until matcher.end() else null }.filter { !it.isEmpty() }.take(MAX_MARKS).toList()
    if (typed.isEmpty()) return said
    return (typed + said.filter { r -> typed.none { it.first <= r.last && r.first <= it.last } }).sortedBy { it.first }.take(MAX_MARKS)
  }

  private companion object {
    /** A line marks this many matches at most: a filter of one letter would mark most of it. */
    const val MAX_MARKS = 200

    const val META = "\\.[]{}()*+?^$|"

    /** What a text that is no expression seldom holds, and one that fails to read does. */
    const val GROUPS = "[]()*+?\\"
  }
}

/** Works out the [LineLook] of each line of a log as shown. */
object LineLooks {
  /**
   * The looks of [lines], the lines shown in their order, for [filter], the text filter. Runs
   * follow [runKey], what tells the sources apart; with none, a log is one run. What a line shows
   * of itself is read once per filter and kept in [read], by line, so a followed log reads its
   * new lines only; the runs, minutes, days and blocks are worked out again, in one cheap pass.
   * A line's day is that of its instant in [zone]; a line without one has none. [places], one per
   * line, are where each stands in the error blocks when they were told over more lines than shown
   * (errors only); without them they are told over [lines].
   */
  fun of(
    lines: List<LogLine>,
    filter: String,
    runKey: ((LogLine) -> Any?)?,
    read: MutableMap<LogLine, LineLook>? = null,
    zone: ZoneId = ZoneId.systemDefault(),
    places: List<ErrorBlocks.Place>? = null,
  ): List<LineLook> {
    val match = filter.takeIf { it.isNotBlank() }?.let(::Match)?.takeUnless { it.hides }
    var lastRun: Any? = NONE
    var lastMinute: String? = null
    // The day of the last line with an instant, and its bounds in epoch milliseconds: a line within them is of that day, unconverted.
    var lastDay: LocalDate? = null
    var dayFrom = Long.MAX_VALUE
    var dayTo = Long.MIN_VALUE
    val blocks = ErrorBlocks()
    return lines.mapIndexed { i, line ->
      val minute = line.time?.let(::minuteOf)
      var newMinute = minute != null && minute != lastMinute
      if (minute != null) lastMinute = minute
      val instant = line.instant
      var day: LocalDate? = null
      val firstDay = instant != null && lastDay == null
      if (instant != null && instant.toEpochMilli().let { it < dayFrom || it >= dayTo }) {
        val of = instant.atZone(zone).toLocalDate()
        if (of != lastDay) day = of
        lastDay = of
        dayFrom = of.atStartOfDay(zone).toInstant().toEpochMilli()
        dayTo = of.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
      }
      // A new day starts a minute: lines split on their own day each show the same clock minute without one.
      if (day != null && minute != null) newMinute = true
      if (line.marker != null) {
        lastRun = NONE
        if (places == null) blocks.next(line)
        return@mapIndexed LineLook(newMinute = newMinute, day = day, firstDay = firstDay)
      }
      val run = runKey?.invoke(line)
      val runStart = lastRun === NONE || run != lastRun
      lastRun = run
      val place = places?.get(i) ?: blocks.next(line)
      // One failure, one mark: an error line inside its source's block (a `Traceback` under its `ERROR`) keeps the red lane only.
      val error = place == ErrorBlocks.Place.OPENS
      val block = place != ErrorBlocks.Place.OUTSIDE
      val own = read?.getOrPut(line) { itself(line, match) } ?: itself(line, match)
      own.copy(runStart = runStart, newMinute = newMinute, day = day, firstDay = firstDay, block = block, closing = block && own.closing, error = error)
    }
  }

  /** What [line] shows of itself, whatever the lines around it: [LineLook.closing] says it names what was thrown, kept in a block only. */
  private fun itself(line: LogLine, match: Match?): LineLook {
    var look = repeated(line)
    // A filter that matches only in what is left out shows it.
    if (match != null && look.from > 0 && match.first(line.text) != null && match.first(line.text, look.from) == null) look = LineLook()
    if (look.tone == null && line.level == null) look = leveled(line.text, look)
    val shown = look.shown(line.text)
    return look.copy(closing = EXCEPTION.containsMatchIn(shown), matches = match?.all(shown).orEmpty())
  }

  /** What a line's leading timestamp or klog header says again of its time, left out within [REPEAT_MS]. */
  private fun repeated(line: LogLine): LineLook {
    val own = line.instant ?: return LineLook()
    STAMP.find(line.text)?.let { m ->
      val stamp = m.groupValues[1].replace(',', '.').replace(' ', 'T')
      val at = runCatching { STAMP_FORMAT.parse(stamp, Instant::from) }.getOrNull() ?: return LineLook()
      return if (abs(at.toEpochMilli() - own.toEpochMilli()) <= REPEAT_MS) LineLook(from = m.range.last + 1) else LineLook()
    }
    KLOG.find(line.text)?.let { m ->
      val (letter, month, day, clock) = m.destructured
      val at =
        runCatching { LocalDate.of(own.atZone(ZoneOffset.UTC).year, month.toInt(), day.toInt()).atTime(LocalTime.parse(clock)).toInstant(ZoneOffset.UTC) }.getOrNull()
          ?: return LineLook()
      if (abs(at.toEpochMilli() - own.toEpochMilli()) > REPEAT_MS) return LineLook()
      val tone = if (letter == "I") LevelTone.QUIET else if (letter == "W") LevelTone.WARN else LevelTone.ERROR
      return LineLook(from = m.range.last + 1, lead = "$letter ", level = 0..0, tone = tone)
    }
    return LineLook()
  }

  /** [look] with the level word of what it shows of [text], when there is one. */
  private fun leveled(text: String, look: LineLook): LineLook {
    val shown = look.shown(text)
    val word = LEVEL_WORD.find(shown)?.groups?.get(1) ?: LEVEL_FIELD.find(shown)?.groups?.get(1) ?: return look
    return look.copy(level = word.range, tone = toneOf(word.value))
  }

  /** The minute of a time as a line shows it (`08:14:03`, `12-09 08:14:03`): all but its seconds. */
  fun minuteOf(time: String): String = time.dropLast(3)

  private val NONE = Any()

  /** A timestamp that says a line's time again by this much at most is left out. */
  private const val REPEAT_MS = 2_000L

  /** An RFC 3339 time with its zone at the start of a line, in square brackets as envoy writes it or bare. */
  private val STAMP = Regex("""^\[?(\d{4}-\d\d-\d\d[T ]\d\d:\d\d:\d\d(?:[.,]\d{1,9})?(?:Z|[+-]\d\d:?\d\d))]?[ \t]+""")

  private val STAMP_FORMAT: DateTimeFormatter =
    DateTimeFormatterBuilder()
      .append(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
      .optionalStart().appendOffset("+HH:MM", "Z").optionalEnd()
      .optionalStart().appendOffset("+HHMM", "Z").optionalEnd()
      .toFormatter()

  /** A klog header: the level letter, the month and day, the time, the thread. */
  private val KLOG = Regex("""^([IWEF])(\d\d)(\d\d) (\d\d:\d\d:\d\d(?:\.\d{1,9})?)\s+\d+ """)

  private const val LEVELS = "TRACE|TRC|DEBUG|DBG|INFO|INF|WARNING|WARN|WRN|ERROR|ERRO|ERR|FATAL|FATA|FTL|PANIC|PNC|CRITICAL|CRIT"

  /** A level word in capitals at the start of a line, bare or in square brackets. */
  private val LEVEL_WORD = Regex("""^\[?($LEVELS)\b""")

  /** A `level=` or `lvl=` field anywhere in a line. */
  private val LEVEL_FIELD = Regex("""\b(?:level|lvl)=["']?((?i:$LEVELS))\b""")

  /** The line that names what was thrown: Python's last line, Java's `Caused by:`. */
  private val EXCEPTION = Regex("""^(?:Caused by: )?[A-Za-z_][\w.$]*(?:Error|Exception)(?::|$)""")
}

/**
 * How a level word is drawn, null for one it does not know, which takes the line's ink. The long
 * and the short forms: zerolog writes err, ftl and pnc, logrus erro, fata and pani, java.util.logging
 * severe. Numbers are pino's and bunyan's levels.
 */
fun toneOf(level: String): LevelTone? =
  when (level.uppercase()) {
    "TRACE", "TRC", "DEBUG", "DBG", "INFO", "INF", "INFORMATION", "NOTICE", "VERBOSE", "DEFAULT", "FINE", "FINER", "FINEST", "CONFIG", "10", "20", "30" -> LevelTone.QUIET
    "WARNING", "WARN", "WRN", "40" -> LevelTone.WARN
    "ERROR", "ERRO", "ERR", "FATAL", "FATA", "FTL", "PANIC", "PNC", "PANI", "DPANIC", "CRITICAL", "CRIT", "ALERT", "EMERG", "EMERGENCY", "SEVERE", "50", "60" -> LevelTone.ERROR
    else -> null
  }

/**
 * Places where a row of a line may break, after the punctuation of paths, lists and pipes, so a
 * long token breaks there rather than inside a number. They are zero-width spaces in the text
 * drawn only: a selection's copy drops them ([strip]).
 */
object LineBreaks {
  const val MARK = '\u200B'

  private const val AFTER = ",/|&;"

  /** Whether a row may break after [i] in [s]: after [AFTER], or a dot between two letters (`cluster.local`, not `18.40`). */
  private fun breaksAfter(s: String, i: Int): Boolean {
    val c = s[i]
    val next = s[i + 1]
    if (next.isWhitespace()) return false
    if (c == '.') return i > 0 && s[i - 1].isLetter() && next.isLetter()
    // Not inside a number written with commas (`1,234,567`).
    if (c == ',' && i > 0 && s[i - 1].isDigit() && next.isDigit()) return false
    return c in AFTER && next !in AFTER
  }

  /** [text] with a break place after each mark of punctuation followed by neither a space nor another mark, and after a dot between two letters. */
  fun insert(text: String): String = insert(AnnotatedString(text)).text

  /** [text] with its break places, its styles kept on their characters. */
  fun insert(text: AnnotatedString): AnnotatedString {
    val s = text.text
    var places: MutableList<Int>? = null
    for (i in 0 until s.length - 1) if (breaksAfter(s, i)) (places ?: ArrayList<Int>().also { places = it }) += i + 1
    val at = places ?: return text
    val out = StringBuilder(s.length + at.size)
    var from = 0
    for (p in at) {
      out.append(s, from, p).append(MARK)
      from = p
    }
    out.append(s, from, s.length)
    // An offset moves by the break places at or before it.
    fun moved(i: Int): Int {
      var n = 0
      while (n < at.size && at[n] <= i) n++
      return i + n
    }
    return AnnotatedString(out.toString(), spanStyles = text.spanStyles.map { AnnotatedString.Range(it.item, moved(it.start), moved(it.end)) })
  }

  /** Where offset [i] of a text is in [broken], the same text with its break places. */
  fun at(broken: String, i: Int): Int {
    var seen = 0
    for ((j, c) in broken.withIndex()) {
      if (c == MARK) continue
      if (seen == i) return j
      seen++
    }
    return broken.length
  }

  /** Where [range] of a text is in [broken], the same text with its break places: one range, break places inside it included. */
  fun range(broken: String, range: IntRange): IntRange = at(broken, range.first) until at(broken, range.last + 1)

  /** [text] without the break places drawn in it. */
  fun strip(text: String): String = if (MARK in text) text.replace(MARK.toString(), "") else text
}

/** Whether a run's name goes on its first line: while it leaves the message [NAME_LEAVES] characters, or half the row, whichever is smaller. */
fun nameInline(rowChars: Int, prefixChars: Int, nameChars: Int): Boolean = rowChars - prefixChars - (nameChars + NAME_GAP) >= minOf(NAME_LEAVES, rowChars / 2)

/** The characters after a name on the first line of its run. */
const val NAME_GAP = 2

/** What the message keeps at least beside a run's name on a wide row. */
private const val NAME_LEAVES = 24

/**
 * Whether lines show their full time: where a row holds [FULL_TIME_FROM] characters, or where the
 * lines are [sparse] ([SparseTime]); else the second, under a rule of the minute.
 */
fun fullTime(rowChars: Int, sparse: Boolean = false): Boolean = sparse || rowChars >= FULL_TIME_FROM

/**
 * A row of this many characters shows the full time on every line: 62 are left to the message,
 * more than the 48 a phone's second leaves it. About 560 dp at font 1.0: a tablet's pane, a wide
 * dock, a phone on its side; not a phone held upright at any font.
 */
const val FULL_TIME_FROM = 72

/** A clock of a line, `08:14:03`. */
const val CLOCK_CHARS = 8

/** The clock of a time as a line shows it: `08:14:03` of `12-09 08:14:03`, a time without a day as it is. */
fun clockPart(time: String): String = if (time.length > CLOCK_CHARS && time[time.length - CLOCK_CHARS - 1] == ' ') time.takeLast(CLOCK_CHARS) else time

/** How many rows a long line shows while folded. */
const val FOLD_ROWS = 3

/**
 * Whether a line is folded to [FOLD_ROWS]: when [longer] than that, unless it shows [whole] (an
 * error line and its block), the reader [opened] it, or, untouched, the filter matches past its
 * fold: the line is the filter's answer. A tap folds it again.
 */
fun folds(opened: Boolean?, longer: Boolean, whole: Boolean, matchPastFold: Boolean): Boolean = longer && !whole && (opened?.not() ?: !matchPastFold)

/**
 * The error blocks of a log, told line after line: an error line outside its source's block opens
 * one, a failure; what that source writes within [BLOCK_MS] of one of its error lines belongs to
 * it. [LineLooks] draws them, [LogReader] counts the failures and keeps them whole with "errors only".
 */
class ErrorBlocks {
  enum class Place { OPENS, INSIDE, OUTSIDE }

  /** The last error line of each source's block. */
  private val opened = HashMap<Pair<String?, String?>, Instant>()

  /** Where [line], the next line of the log, stands. An event of the log ends its source's blocks. */
  fun next(line: LogLine): Place {
    if (line.marker != null) {
      opened.keys.removeAll { it.first == line.source }
      return Place.OUTSIDE
    }
    val key = line.source to line.container
    val last = opened[key]
    val inBlock = last != null && line.instant != null && abs(line.instant.toEpochMilli() - last.toEpochMilli()) <= BLOCK_MS
    when {
      // Every error line carries the block on: a traceback written over a few writes stays one block.
      line.isError && line.instant != null -> opened[key] = line.instant
      !line.isError && !inBlock -> opened.remove(key)
    }
    return when {
      line.isError && !inBlock -> Place.OPENS
      inBlock -> Place.INSIDE
      else -> Place.OUTSIDE
    }
  }

  private companion object {
    /** Lines of one source within this many milliseconds of the last error line of a block belong to it: a stack is written at once. */
    const val BLOCK_MS = 20L
  }
}
