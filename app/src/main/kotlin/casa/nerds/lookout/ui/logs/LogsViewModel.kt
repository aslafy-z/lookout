package casa.nerds.lookout.ui.logs

import android.os.SystemClock
import casa.nerds.lookout.kube.instant
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.Flow
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.TxtException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.PageReads
import casa.nerds.lookout.data.PodsNow
import casa.nerds.lookout.data.followPods
import casa.nerds.lookout.data.Wait
import casa.nerds.lookout.data.Waiting
import casa.nerds.lookout.ui.components.pageScope
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.integrations.LogPaging
import casa.nerds.lookout.integrations.LogSubject
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.integrations.StoredLine
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.ContainerRole
import casa.nerds.lookout.kube.LogContainer
import casa.nerds.lookout.kube.PodList
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.kube.WorkloadRef
import java.time.Instant
import java.time.temporal.ChronoUnit
import casa.nerds.lookout.data.Held
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * One log line; [source] is the pod it came from when several are merged, [container] the
 * container that wrote it, [severe] a level the line carries (kernel err, klog E) that the text
 * alone would not show. [text] is clean of escape codes ([Ansi]): a filter, a copy, a resume and
 * the times read in it never see one.
 */
data class LogLine(
  val time: String?,
  val text: String,
  val instant: Instant? = null,
  val source: String? = null,
  val severe: Boolean = false,
  /** Set on a structured line read apart: its level, and the fields besides the message in [text]. */
  val level: String? = null,
  val fields: List<Pair<String, String>> = emptyList(),
  /** Set on an event of the log (a pod joined, left, restarted) rather than a line a pod wrote. */
  val marker: LogMarker? = null,
  /**
   * The time a Go log or klog line carries, as written, to the microsecond where it has them: a
   * replay is matched on it, the same at every read, where [time] keeps the second on the phone's
   * clock. Left out of [equals] and [hashCode]: a line's equality is its text and the clock shown,
   * which a pod log's resume and a line's identity in the list rely on; [Resume] compares it itself.
   */
  val stamp: String? = null,
  /** The runs of [text] its SGR codes styled, read once where the line is made; left out of [equals], as they come with the text. */
  val styles: List<AnsiRun> = emptyList(),
  /**
   * Which line this is, unique in the process: a list keys its rows on it, so a row keeps its
   * state as lines come. Kept by [copy] (a line read apart is the same line), left out of [equals]
   * (a line a stream sends again is the same as the one shown).
   */
  val seq: Long = SEQ.incrementAndGet(),
  val container: String? = null,
) {
  override fun equals(other: Any?): Boolean =
    this === other ||
      other is LogLine && time == other.time && text == other.text && instant == other.instant && source == other.source && container == other.container && severe == other.severe && level == other.level && fields == other.fields && marker == other.marker

  override fun hashCode(): Int = java.util.Objects.hash(time, text, instant, source, container, severe, level, fields, marker)

  /** Worked out once, where the line is made: a list asks every line at each pass. */
  val isError: Boolean = severe || ErrorWords.matches(text)

  /** The fields as one line, `key=value key=value`. */
  val fieldText: String = if (fields.isEmpty()) "" else fields.joinToString(" ") { (k, v) -> "$k=$v" }

  /** What a filter or a copy sees: the message and its fields. */
  val fullText: String
    get() = if (fields.isEmpty()) text else "$text $fieldText".trim()

  companion object {
    private val SEQ = java.util.concurrent.atomic.AtomicLong()

    private val CLOCK = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")

    private val DAY_CLOCK = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

    /** [instant] on the phone's clock: logs carry UTC, the reader lives in their own time zone. */
    fun clock(instant: Instant): String = CLOCK.format(instant.atZone(java.time.ZoneId.systemDefault()))

    /** [instant] on the clock of [zone], with its day when that is not [today]. */
    private fun dated(instant: Instant, zone: java.time.ZoneId, today: java.time.LocalDate): String {
      val local = instant.atZone(zone)
      return if (local.toLocalDate() == today) CLOCK.format(local) else DAY_CLOCK.format(local)
    }

    /**
     * A line a log store kept. Its time carries the day when that is not [today], since a
     * history goes back a week. [tagged] names its pod on it, for a workload's history. Fields
     * its collector read apart are told as [StructuredLog] tells those of a JSON line.
     */
    fun stored(line: StoredLine, tagged: Boolean, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), today: java.time.LocalDate = java.time.LocalDate.now(zone)): LogLine {
      val time = dated(line.time, zone, today)
      val source = line.pod.takeIf { tagged }
      val text = Ansi.parse(written(line.text))
      if (line.fields.isEmpty()) return LogLine(time, text.text, line.time, source, styles = text.runs, container = line.container)
      val read = StructuredLog.ofFields(text.text, line.fields.map { (k, v) -> k to Ansi.strip(v) })
      return LogLine(time, text.text, line.time, source, severe = read.severe, level = read.level, fields = read.fields, styles = text.runs, container = line.container)
    }

    /** A line with no time of its own to read, as written but for its escape codes. */
    fun plain(raw: String): LogLine = Ansi.parse(raw).let { LogLine(null, it.text, styles = it.runs) }

    /** Talos runs on UTC: a wall-clock time from its logs, for today, on the phone's clock. */
    private fun utcClock(hms: String): String =
      runCatching { clock(java.time.LocalDate.now(java.time.ZoneOffset.UTC).atTime(java.time.LocalTime.parse(hms)).toInstant(java.time.ZoneOffset.UTC)) }.getOrDefault(hms)

    /** The lines of a log read whole. Only `\n` ends one, as in the stream that follows it: the `\r` of a progress bar are inside its line. */
    fun split(text: String): List<String> = text.split('\n').map { it.removeSuffix("\r") }.filter { it.isNotEmpty() }

    /**
     * What a terminal leaves of [raw], whose `\r` go back to the start of the line: what follows the
     * last one, after the time the API put before the line.
     */
    internal fun written(raw: String): String {
      val last = raw.trimEnd('\r').lastIndexOf('\r')
      if (last < 0) return raw
      val space = raw.indexOf(' ')
      val stamped = space in 20..40 && space < last && raw[4] == '-' && raw[10] == 'T'
      return (if (stamped) raw.substring(0, space + 1) else "") + raw.substring(last + 1)
    }

    /**
     * Splits the RFC 3339 timestamp the API adds with timestamps=true. Its time carries the day
     * when that is not [today]: the last lines of a quiet container can be days old. [container]
     * is the container that wrote it.
     */
    fun parse(raw: String, source: String? = null, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), today: java.time.LocalDate = java.time.LocalDate.now(zone), container: String? = null): LogLine {
      val clean = Ansi.parse(written(raw))
      return timed(clean, source, zone, today, container) ?: LogLine(null, clean.text, source = source, styles = clean.runs, container = container)
    }

    /**
     * [line] split at the RFC 3339 timestamp it starts with, else null: the API's, a space after
     * it, or a logger's own, a tab after it as zap's console encoder writes it.
     */
    private fun timed(line: AnsiText, source: String?, zone: java.time.ZoneId, today: java.time.LocalDate, container: String? = null): LogLine? {
      val raw = line.text
      val space = raw.indexOfFirst { it == ' ' || it == '\t' }
      val head = if (space > 0) raw.substring(0, space) else ""
      if (head.length < 20 || head[4] != '-' || head[10] != 'T') return null
      val instant = runCatching { if (head.endsWith('Z')) Instant.parse(head) else java.time.OffsetDateTime.parse(head, OFFSET_TIME).toInstant() }.getOrNull()
      val rest = line.drop(space + 1)
      return LogLine(instant?.let { dated(it, zone, today) } ?: head.substring(11, 19), rest.text, instant, source, styles = rest.runs, container = container)
    }

    /**
     * [lines] with each of [more] placed after the last line not later than it: followed pods catch
     * up at once, so a line can arrive after newer lines of another pod.
     */
    fun insertAll(lines: List<LogLine>, more: List<LogLine>): List<LogLine> {
      if (more.isEmpty()) return lines
      val all = ArrayList<LogLine>(lines.size + more.size).apply { addAll(lines) }
      for (line in more) {
        val at = line.instant
        if (at == null) {
          all += line
          continue
        }
        var i = all.size
        while (i > 0 && (all[i - 1].instant ?: Instant.MIN) > at) i--
        all.add(i, line)
      }
      return all
    }

    /**
     * A time with its offset, with a colon (RFC 3339, which [Instant.parse] takes only from Java
     * 12, and not on every Android release) or without (zap's ISO 8601): `2026-12-04T11:00:05.123+0100`.
     */
    private val OFFSET_TIME =
      java.time.format.DateTimeFormatterBuilder()
        .append(java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        .optionalStart().appendOffset("+HH:MM", "Z").optionalEnd()
        .optionalStart().appendOffset("+HHMM", "Z").optionalEnd()
        .toFormatter()

    private val DMESG = Regex("""^(\w+):\s+(\w+): \[(\d{4}-\d\d-\d\dT(\d\d:\d\d:\d\d)[^\]]*)\]: (.*)$""")
    private val SEVERE_KERNEL = setOf("emerg", "alert", "crit", "err")
    private val GO_LOG = Regex("""^(\d{4}/\d\d/\d\d (\d\d:\d\d:\d\d)(?:\.\d+)?) (.*)$""")
    private val KLOG = Regex("""^([IWEF])(\d{4} (\d\d:\d\d:\d\d)\.\d+)\s+\d+ (.*)$""")
    /** A clock alone, as colored console loggers (zerolog, zap's console) start a line: `23:27:26 INF …`. */
    private val CLOCK_LOG = Regex("""^((\d\d:\d\d:\d\d)(?:\.\d+)?)\s+(.*)$""")
    private val JSON_TS = Regex(""""ts":"(\d{4}-\d\d-\d\dT[^"]+)"""")
    private val JSON_LEVEL = Regex(""""level":"(error|fatal|panic|dpanic)"""")

    /**
     * A kernel message as Talos sends it: `kern:    err: [2026-12-04T10:00:05.1Z]: text`. The
     * kernel buffer goes back to the boot, so its time carries the day when that is not [today].
     */
    fun parseDmesg(raw: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), today: java.time.LocalDate = java.time.LocalDate.now(zone)): LogLine {
      val clean = Ansi.parse(raw)
      val m = DMESG.find(clean.text) ?: return LogLine(null, clean.text, styles = clean.runs)
      val (facility, level, stamp, hms) = m.destructured
      val instant = runCatching { Instant.parse(stamp) }.getOrNull()
      val text = clean.drop(m.groups[5]!!.range.first).after("$facility.$level  ")
      return LogLine(instant?.let { dated(it, zone, today) } ?: hms, text.text, instant, severe = level in SEVERE_KERNEL, styles = text.runs)
    }

    /**
     * A Talos service log line, in whichever format the service writes: RFC 3339, Go log, klog, a
     * clock alone or JSON. The time is read from the clean text, where a colored logger's codes
     * around it are gone.
     */
    fun parseService(raw: String): LogLine {
      val clean = Ansi.parse(raw)
      val text = clean.text
      fun rest(m: MatchResult, group: Int) = clean.drop(m.groups[group]!!.range.first)
      timed(clean, null, java.time.ZoneId.systemDefault(), java.time.LocalDate.now())?.let { return it }
      GO_LOG.find(text)?.let { m -> return rest(m, 3).let { LogLine(utcClock(m.groupValues[2]), it.text, stamp = m.groupValues[1], styles = it.runs) } }
      KLOG.find(text)?.let { m -> return rest(m, 4).let { LogLine(utcClock(m.groupValues[3]), it.text, severe = m.groupValues[1] == "E" || m.groupValues[1] == "F", stamp = m.groupValues[2], styles = it.runs) } }
      CLOCK_LOG.find(text)?.let { m -> return rest(m, 3).let { LogLine(utcClock(m.groupValues[2]), it.text, stamp = m.groupValues[1], styles = it.runs) } }
      JSON_TS.find(text)?.let { m ->
        val time = runCatching { clock(Instant.parse(m.groupValues[1])) }.getOrElse { m.groupValues[1].drop(11).take(8) }
        return LogLine(time, text, severe = JSON_LEVEL.containsMatchIn(text), styles = clean.runs)
      }
      return LogLine(null, text, styles = clean.runs)
    }

    /** The lines [filter] keeps, as [Match] reads it. */
    fun filter(lines: List<LogLine>, filter: String): List<LogLine> {
      if (filter.isBlank()) return lines
      val match = Match(filter)
      // A line read apart shows its level before its text: a filter reads them as one, as the line is shown.
      return lines.filter { match.keeps(if (it.level == null) it.fullText else "${it.level} ${it.fullText}") }
    }

    /** Interleaves the lines of several pods by time; lines without a time keep their place after the one before. */
    fun merge(sources: List<List<LogLine>>): List<LogLine> {
      if (sources.size == 1) return sources.single()
      return sources
        .flatMap { lines ->
          var last = Instant.MIN
          lines.map { l -> (l.instant ?: last).also { last = it } to l }
        }
        .sortedBy { it.first }
        .map { it.second }
    }
  }
}

data class LogsUiState(
  /** The pods whose logs are read and followed, at most [PodLogs.MAX_FOLLOWED] of [allPods] and [PodLogs.MAX_STREAMS] streams. */
  val pods: List<String> = emptyList(),
  /** Every pod of the log's pod or workload that has not ended. */
  val allPods: List<String> = emptyList(),
  /** Fewer pods are followed than could be for their number: their streams reached [PodLogs.MAX_STREAMS]. */
  val streamCapped: Boolean = false,
  val onlyPod: String? = null,
  /** Every container of the pods, init, sidecar and debug ones included, each marked by what it is to its pod. */
  val containers: List<LogContainer> = emptyList(),
  /** The containers All containers reads ([PodLogs.allRead]). */
  val allContainers: List<String> = emptyList(),
  /** Containers that restarted at least once, in any of the pods, init ones included: only they have a previous run. */
  val restarted: Set<String> = emptySet(),
  /** Every container of [allContainers] is read; else [container] alone. */
  val all: Boolean = false,
  /** The container read when not [all]; null lets the kubelet pick the only one. */
  val container: String? = null,
  /** With [all], the container whose lines alone are shown. */
  val onlyContainer: String? = null,
  val previous: Boolean = false,
  /** The live log is followed: new lines show as they come. Only a person turns it off (Pause, a scroll up). */
  val follow: Boolean = false,
  /** Live lines that came while the log was paused, shown when it is followed again. */
  val held: List<LogLine> = emptyList(),
  val filter: String = "",
  val lines: List<LogLine> = emptyList(),
  val loading: Boolean = true,
  val error: ReadFailure? = null,
  /** The log store that is on (its name), which a history can be read from; null without one. */
  val store: String? = null,
  /** Showing what the store kept, over [window], not the live stream. */
  val history: Boolean = false,
  val window: MetricWindow = HISTORY_WINDOW,
  /** The pod, or every pod of the workload, is no longer in the cluster: only the store has its lines. */
  val gone: Boolean = false,
  /** The pods the history shown has lines of, past ones included. */
  val historyPods: List<String> = emptyList(),
  /** What is past the oldest line shown: of a history, the store's window; of a live log or a previous run, the node's. */
  val older: Older = Older.MORE,
  /** The streams whose oldest line the node gives is shown ([LogStream.key]): nothing older is read of them. */
  val started: Set<String> = emptySet(),
  /** Lines that waited and were dropped past [held]'s cap: a read back asks for them too, to find the lines shown. */
  val dropped: Int = 0,
  /** The lines are those this log showed when it was last left, at that time: it could not be opened again ([error] says why). */
  val heldSince: Instant? = null,
  /** The lines missing at a marker, asked for from it. */
  val reading: HoleRead? = null,
  /** The markers of skipped lines ([LogLine.seq]) the log store had nothing for. */
  val unstored: Set<Long> = emptySet(),
) {
  /** The containers read. */
  val read: List<String>
    get() = if (all) allContainers else listOfNotNull(container)

  /** Lines name their container: several are read. */
  val byContainer: Boolean
    get() = all && allContainers.size > 1

  /** The container whose lines alone are shown, whether it is the one read or a filter of all: what a history asks for, an export is named after. */
  val shownContainer: String?
    get() = if (all) onlyContainer else container

  /** The lines of the pod and container picked, before the text filter; a marker of the whole pod stays with a container's lines. */
  val fromPod: List<LogLine>
    get() =
      if (onlyPod == null && onlyContainer == null) lines
      else lines.filter { (onlyPod == null || it.source == onlyPod) && (onlyContainer == null || it.container == onlyContainer || it.marker != null && it.container == null) }

  /** How many pods are followed now: one deleted keeps its lines and its color among [pods]. */
  val followedPods: Int
    get() = pods.count { it in allPods }

  /** The pods whose lines are on screen: the running ones of a live log, those found in a history. */
  val shownPods: List<String>
    get() = if (history) historyPods else pods

  companion object {
    /** A day: the newest lines come first whatever the window, and a pod gone since yesterday is still found. */
    val HISTORY_WINDOW = MetricWindow.DAY
  }
}

/** Paused by a person: lines that come wait in [LogsUiState.held]. */
internal fun LogsUiState.paused(): LogsUiState = copy(follow = false)

/**
 * Followed again: the lines that waited show in their place, at most [max], the newest: lines read
 * back past it go, and with them what was known of the start of the streams. A read back on its
 * way or failed is left.
 */
internal fun LogsUiState.followed(max: Int): LogsUiState {
  val all = LogLine.insertAll(lines, held)
  return copy(follow = true, lines = all.takeLast(max), held = emptyList(), dropped = 0, reading = null).cut(all.size > max || held.any { it.marker?.hole == true }, older == Older.FAILED)
}

/** A batch of live lines: in place while followed, else waiting. It never changes whether the log is followed. */
internal fun LogsUiState.received(batch: List<LogLine>, max: Int): LogsUiState {
  if (!follow) return copy(held = (held + batch).takeLast(max), dropped = dropped + maxOf(0, held.size + batch.size - max))
  val all = LogLine.insertAll(lines, batch)
  return copy(lines = all.takeLast(max)).cut(all.size > max || batch.any { it.marker?.hole == true }, failed = false)
}

/** Lines dropped from the top or a hole among them ([cut]), or none: what is past the oldest line then, and the failure of a read back left ([failed]). */
private fun LogsUiState.cut(cut: Boolean, failed: Boolean): LogsUiState =
  if (history) this else copy(older = older.kept(cut), started = if (cut) emptySet() else started, error = if (failed) null else error)

/** The streams [keys] may have older lines than the ones shown: a read back asks for them. */
internal fun LogsUiState.unstarted(keys: Collection<String>): LogsUiState = copy(started = started - keys.toSet(), older = if (older == Older.START && keys.isNotEmpty()) Older.MORE else older)

/** With the containers the pods have now: a filter on one that is gone shows every line again. */
internal fun LogsUiState.offering(containers: List<LogContainer>, allContainers: List<String>): LogsUiState =
  if (containers.isEmpty() || containers == this.containers && allContainers == this.allContainers) this
  else copy(containers = containers, allContainers = allContainers, onlyContainer = onlyContainer?.takeIf { it in allContainers })

/** Whether the one container read is in no pod any more. */
internal fun LogsUiState.readsGone(): Boolean = !all && container != null && containers.none { it.name == container }

/** A previous run is read only of a container that ran before: otherwise back to the live log, followed. */
internal fun LogsUiState.runChecked(): LogsUiState = if (!previous || read.any { it in restarted }) this else copy(previous = false, follow = true)

/**
 * [choice] picked among the containers, null for All containers: reading them all, one of them
 * is shown alone and the others stay read (a history reads the one shown again); a container All containers leaves out (a debug one),
 * or any while one is read alone, is read instead. With the state, whether the streams are read
 * again.
 */
internal fun LogsUiState.choose(choice: String?): Pair<LogsUiState, Boolean> =
  when {
    choice == null && all -> copy(onlyContainer = null) to false
    choice == null -> copy(all = true, onlyContainer = null).runChecked() to true
    // A history asks the store for any container, gone ones included.
    all && (choice in allContainers || history) -> copy(onlyContainer = choice) to false
    else -> copy(all = false, container = choice, onlyContainer = null).runChecked() to true
  }

/** The containers whose run before a tap on Previous reads: those read now that ran before, else any of the log that did. */
internal val LogsUiState.ranBefore: List<String>
  get() = read.filter { it in restarted }.ifEmpty { restarted.sortedBy { name -> containers.indexOfFirst { it.name == name } } }

/**
 * The previous run, read. A container read or shown alone that never ran before gives way to the
 * ones that did ([ranBefore]), so the run that crashed is one tap away whatever is on screen.
 */
internal fun LogsUiState.toPrevious(): LogsUiState {
  val picked =
    when {
      read.none { it in restarted } -> if (ranBefore.any { it in allContainers }) copy(all = true, onlyContainer = null) else copy(all = false, container = ranBefore.firstOrNull() ?: container, onlyContainer = null)
      onlyContainer != null && onlyContainer !in restarted -> copy(onlyContainer = null)
      else -> this
    }
  return picked.copy(history = false, previous = true, follow = false, held = emptyList())
}

/** The live log, followed, back from a previous run: of every pod, when the one shown alone is the one the log [opened] on and nobody picked. */
internal fun LogsUiState.toLive(opened: String?): LogsUiState = copy(previous = false, follow = true, held = emptyList(), onlyPod = onlyPod.takeIf { it != opened })

/**
 * The previous run of [container] of [pod], from the marker of its restart among the lines: that
 * container shown alone, and its pod in a workload's log ([tagged]: a pod's lines carry no pod).
 * A marker of the one container read names none. Null where that container has no run before.
 */
internal fun LogsUiState.previousOf(pod: String?, container: String?, tagged: Boolean): LogsUiState? {
  val c = container ?: this.container ?: return null
  if (c !in restarted) return null
  val picked = if (all && c in allContainers) copy(onlyContainer = c) else copy(all = false, container = c, onlyContainer = null)
  return picked.copy(previous = true, follow = false, held = emptyList(), onlyPod = if (tagged) pod else onlyPod)
}

/**
 * Whether the stream of a pod that [state] tells of opens again, now that its container stands as
 * [status], running: the stream ended with a container that exited (this one is its restart), or
 * failed. Once per start of the container: [revivedFor] is the start it was opened again for last
 * ([revivedFor] of its status then). The stream of a pod deleted then [madeAgain] under its name opens again too, on the new pod.
 */
internal fun reopens(state: TailState?, status: ContainerStatus?, revivedFor: String?, madeAgain: Boolean = false): Boolean {
  if (status?.state?.running == null) return false
  val down = state is TailState.Failed || state is TailState.Ended && (state.end is TailEnd.Exited || madeAgain)
  return down && revivedFor != revivedFor(status)
}

/** Whether [now] is another pod than the one [before] read under the same name (a StatefulSet's, a mirror pod). */
internal fun madeAgain(before: KubePod?, now: KubePod): Boolean = before != null && before.metadata.uid.isNotEmpty() && now.metadata.uid.isNotEmpty() && before.metadata.uid != now.metadata.uid

/**
 * Where the marker of a restart goes, between the last lines of the run that ended and the first
 * of the new one: at the start of the second the new run [started] (the API gives it to the
 * second), unless the run that ended wrote its last line, [lastOld], within that second (a restart
 * at once): then at that line, which the marker follows. Without a start, at the end of the second
 * the old run [finished]; without either, [now].
 */
internal fun restartAt(started: Instant?, finished: Instant?, lastOld: Instant?, now: Instant): Instant {
  if (started == null) return finished?.plusMillis(SECOND_END) ?: now
  return lastOld?.takeIf { !it.isBefore(started) && it.isBefore(started.plusSeconds(1)) } ?: started
}

/**
 * Whether the marker of a restart the count shows waits for the next read of the pods: while the
 * stream of the run that ended has not stopped since the last read ([stopped]), the line it last
 * sent is not known to be that run's last ([restartAt]). It waits once ([waited]); a stream that
 * ended with its container ([ranAgain]) has stopped.
 */
internal fun restartWaits(ranAgain: Boolean, stopped: Boolean, waited: Boolean): Boolean = !ranAgain && !stopped && !waited

/** A time the API gives to the second, plus this, is the end of that second: a marker there follows the lines written within it, which carry their nanoseconds. */
private const val SECOND_END = 999L

/** The start of [status]'s container a stream is opened again for: its time, or one mark for a container that does not tell it. */
internal fun revivedFor(status: ContainerStatus): String = status.state.running?.startedAt ?: "?"

/** The lines of a history, [stored] newest first, past the [shown] ones on screen: oldest first, as the pane lays a log out. */
internal fun olderOf(stored: List<StoredLine>, shown: Int, tagged: Boolean): List<LogLine> = stored.drop(shown).asReversed().map { LogLine.stored(it, tagged) }

/** What is past the oldest line of a history on screen. */
enum class Older {
  /** Older lines may be kept: scrolling up asks for them. */
  MORE,
  LOADING,

  /** The window starts here. */
  START,

  /** As many lines as a history holds are loaded. */
  CAP,

  /** The last page could not be read; the error says why. */
  FAILED,
}

/**
 * Reads one run's log with [read]. Seconds after a restart the kubelet can still answer that it
 * has no log for the previous run, which it reads a moment later: that run is asked once more,
 * [retryMs] later, before it is said to be gone.
 */
internal suspend fun readRunLog(previous: Boolean, retryMs: Long = 2_000, read: suspend () -> String): String {
  var text = read()
  if (previous && text.startsWith(NO_RUN_LOG)) {
    delay(retryMs)
    text = read()
  }
  if (text.startsWith(NO_RUN_LOG)) refuse(txt(R.string.logs_unavailable))
  return text
}

/** How the kubelet answers, as a log, for a run whose log it does not have. */
private const val NO_RUN_LOG = "unable to retrieve container logs"

/**
 * Shows the last lines of one container, or of all of them merged by time, the current or the
 * previous run, and can follow them, each container of each pod on a stream of its own
 * ([LogStream]). For a workload, the same containers of each of its pods, merged by time. With a
 * log store in the cluster, it also shows what the store kept, a page at a time from the newest
 * line back, which is all there is of a pod that is gone.
 */
/** The key of the log [key] among the logs its cluster holds ([ClusterData.logs]). */
internal fun heldLogKey(key: LogsKey) = "logs|${key.copy(history = false, until = null)}"

/** Whether the selected cluster holds lines of the log [key] from an earlier visit, which it shows offline. */
fun LookoutApplication.holdsLog(key: LogsKey): Boolean = clusters.selected.value?.let { data(it).logs[heldLogKey(key)] } != null

/** How many of its newest lines a live log keeps when it is held ([ClusterData.logs]). */
const val HELD_LOG_LINES = 500

/**
 * What a live log left now is held as: its newest [HELD_LOG_LINES] lines, not followed; null for
 * one with nothing to show again (no line, a history, a previous run, lines held already).
 */
internal fun LogsUiState.toHold(): LogsUiState? =
  if (lines.isEmpty() || history || previous || heldSince != null) null
  else copy(lines = lines.takeLast(HELD_LOG_LINES), older = if (lines.size > HELD_LOG_LINES) Older.MORE else older, follow = false, held = emptyList(), loading = false, error = null, reading = null)

/**
 * This log, which could not be opened ([failure]): with no line of its own, on the lines its
 * cluster [held] of it, dated by when they were left, its history over the window it was opened
 * on; else as it is, with the failure.
 */
internal fun LogsUiState.failedOpening(failure: ReadFailure, held: Held.Value<Any>?): LogsUiState {
  val shown = held?.takeIf { lines.isEmpty() }?.let { h -> (h.value as? LogsUiState)?.copy(heldSince = Instant.ofEpochMilli(h.readAt), window = window) } ?: this
  return shown.copy(loading = false, error = failure)
}

class LogsViewModel(private val app: LookoutApplication, private val key: LogsKey, page: PageReads? = null) : ViewModel(pageScope(page)) {

  // The current run follows from the start; a previous run has nothing more to come.
  private val _state =
    MutableStateFlow(
      LogsUiState(
        container = key.container,
        previous = key.previous,
        follow = !key.previous,
        window = key.until?.let { MetricWindow(MetricWindow.HOUR.duration, Instant.ofEpochSecond(it)) } ?: LogsUiState.HISTORY_WINDOW,
      )
    )
  val state: StateFlow<LogsUiState> = _state.asStateFlow()
  private var loadJob: Job? = null

  /** The live streams of the containers of the pods read, one each ([LogStream.key]), kept open by themselves. */
  private val tail =
    LiveTail(
      viewModelScope,
      open = ::openStream,
      // A stream the network broke says nothing of its pod; one that closed, or that the API server refused, may have ended with it.
      ended = { source, broke -> if (broke is IOException && broke !is KubeApiException) null else withTimeoutOrNull(END_CHECK_MS) { podEnd(source) } },
      describe = app::failure,
      shown = ::shownOf,
      deliver = ::deliver,
      onEnd = ::left,
      startOf = { starts[it] },
      ranSince = ::ranSince,
    )

  /** A workload's lines name their pod, so pods can come and go while it is followed; a pod's log is its own. */
  private val tagged = key.kind != "Pod"

  /** Reads the pods again while the log is live, for the ones that join, leave or restart. */
  private var watchJob: Job? = null

  /** The restarts of each container followed, by stream, as last seen. */
  private val restarts = HashMap<String, Int>()

  /** [LiveTail.stops] of each stream at the last read of the pods. */
  private val stopsRead = HashMap<String, Int>()

  /** Streams whose restart waits one read of the pods for the stream of the run that ended to stop. */
  private val restartHeld = HashSet<String>()

  /** The pods deleted while the log was followed, left out of the pods read when it is read again. */
  private val deleted = HashSet<String>()

  /** The streams of a pod's own log whose pod was made again under its name, until the container of the new one runs. */
  private val again = HashSet<String>()

  /** The container start each stream was last opened again for, after it failed or ended. */
  private val revived = HashMap<String, String>()

  /**
   * Where each stream starts while it has no line to follow on from: its container's start, else
   * its pod's (one that joined, or not started at the load), so the lines written before it
   * opened, or while it was down, are read.
   */
  private val starts = HashMap<String, Instant>()

  /** The streams whose container had not started at the load: the container's start replaces the pod's once it runs. */
  private val waiting = HashSet<String>()

  /** The streams read since the load, open or not: an init container of a pod followed that is not one of them started since. */
  private val known = HashSet<String>()

  /** The streams opened once since the load: one opened again with no line shown may have written more than it asks for. */
  private val openedOnce = HashSet<String>()

  /** Each pod as last read. */
  private val lastRead = HashMap<String, KubePod>()

  /** How each stream stands, by [LogStream.key]; empty while nothing streams (a history, a previous run). */
  val tailStates: StateFlow<Map<String, TailState>> = tail.states
  val reconnected: StateFlow<Reconnected?> = tail.reconnected
  val lastLineAt: StateFlow<Instant?> = tail.lastLineAt

  private val arrivals = Arrivals()

  /** The last batch of live lines that came while followed, for its brief tint; none since a batch that gets no tint. */
  val arrival: StateFlow<Arrival?> = arrivals.current

  /** Whether the screen is in the foreground: streams are opened again only then. */
  private var foreground: Boolean
    get() = front.value
    set(value) {
      front.value = value
    }
  private val front = MutableStateFlow(true)

  /** Every pod by name, in the order they are taken to be read: the ones a person picked, then [PodLogs.followed]'s. */
  private var order: List<String> = emptyList()
  private var data: ClusterData? = null

  /** The lines of the history shown as the store answered them, newest first, and the time to ask the next page before. */
  private var stored: List<StoredLine> = emptyList()
  private var before: Instant? = null
  private var windowStart: Instant = Instant.EPOCH

  /** The streams whose lines a live log or a previous run shows: what a read back asks the kubelet for. */
  private var readStreams: List<LogStream> = emptyList()

  /** A read back of a live log or a previous run on its way. */
  private var olderJob: Job? = null

  /** The look for where the store stops, once a history's newest lines are shown. */
  private var endsJob: Job? = null

  /** How many lines the last read back asked for: a retry asks for them again. */
  private var olderWant = ReadBack.PAGE

  /** The log's key among the logs its cluster holds ([ClusterData.logs]); before [open], which may need it at once. */
  private val heldKey = heldLogKey(key)

  /** The opening on its way, which a second ask joins. */
  private var opening: Job? = null

  init {
    // Another network (or none, or one again): the streams open again on it; one left on the old network may hang without failing.
    viewModelScope.launch {
      app.defaultNetwork.drop(1).collect { network ->
        if (foreground) tail.reopen(all = true, force = true)
        // A log that could not be opened (held lines, or the failure alone) opens as soon as a network is back.
        if (network != null && order.isEmpty() && !_state.value.history && _state.value.error != null) open()
      }
    }
    // Signed in again: what the end of the last sign-in stopped is read or opened again, as when a network is back.
    viewModelScope.launch {
      app.signedInTo.collect { cluster ->
        if (cluster != app.currentData()?.key) return@collect
        val s = _state.value
        val older = s.older == Older.FAILED && s.lines.isNotEmpty()
        if (!older && s.error?.kind?.connection == true) retry()
        else {
          if (foreground) tail.reopen(all = false)
          if (older) retryOlder()
        }
      }
    }
    // The cluster's cache was cleared (another identity, say): the streams open again on the new connection.
    viewModelScope.launch {
      val generation = app.currentData()?.generation ?: return@launch
      generation.drop(1).collect { if (foreground) tail.reopen(all = true, force = true) }
    }
    open()
  }

  /**
   * Finds the pods and opens their log. When that fails, a log this cluster held from an earlier
   * visit shows its lines, dated by when it was left ([LogsUiState.heldSince]), with the failure.
   */
  private fun open(): Job =
    opening?.takeIf { it.isActive } ?: viewModelScope.launch {
      var d: ClusterData? = null
      try {
        d = app.currentData() ?: refuse(txt(R.string.error_no_cluster))
        data = d
        // Without a log store the screen is the live log alone, whatever kept discovery from answering.
        val store = runCatching { d.logStore() }.getOrNull()?.kind?.title
        _state.update { it.copy(store = store) }
        val pods =
          try {
            d.call(Priority.USER) { c -> if (key.kind == "Pod") listOf(c.getPod(key.namespace, key.name)) else workloadPods(c) }
          } catch (e: KubeApiException) {
            if (e.code != 404 || store == null) throw e
            emptyList()
          }
        if (pods.isEmpty()) {
          if (store == null) refuse(txt(R.string.logs_no_pods))
          // Nothing runs to read a log from: what the store kept is all there is, of every container.
          _state.update { it.copy(gone = true, history = true, follow = false, previous = false, all = true) }
          loadHistory()
          return@launch
        }
        pods.forEach { lastRead[it.metadata.name] = it }
        val containers = PodLogs.containers(pods)
        val first = PodLogs.opening(pods, key.container?.takeIf { asked -> containers.any { it.name == asked } })
        order = PodLogs.followed(pods, max = pods.size).map { it.metadata.name }
        // A run before the current one is read only where there was one.
        _state.update {
          // Opened over held lines, the container picked on them stays when the pods still have it.
          val keepPick = it.heldSince != null && (it.all || containers.any { c -> c.name == it.container })
          it
            .copy(allPods = order.sorted(), containers = containers, allContainers = PodLogs.allRead(pods), all = if (keepPick) it.all else first.all, container = if (keepPick) it.container else first.container, restarted = PodLogs.restarted(pods), previous = key.previous, follow = !key.previous, lines = if (it.heldSince != null) emptyList() else it.lines, heldSince = null)
            .runChecked()
            .let { s -> if (s.previous) s.copy(onlyPod = key.pod?.takeIf { p -> p in order }) else s }
        }
        if (key.history && store != null) setHistory(true, asked = false) else reload()
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        val failure = app.failure(e)
        val held = d?.logs?.get(heldKey)
        _state.update { it.failedOpening(failure, held) }
      }
    }.also { opening = it }

  /** A live log left with lines is held by its cluster, to show them if it cannot be opened again (offline, say). */
  override fun onCleared() {
    _state.value.toHold()?.let { data?.logs?.keep(heldKey, it, System.currentTimeMillis()) }
    super.onCleared()
  }

  /** The pods of the workload of [key] that have not ended ([ofWorkload]); none when it is gone. */
  private suspend fun workloadPods(c: KubeClient): List<KubePod> = workloadList(c)?.items.orEmpty().ofWorkload()

  /**
   * The pods the label selector of the workload of [key] picks, every pod of its namespace for a
   * kind with no selector to read; null when the workload is gone.
   */
  private suspend fun workloadList(c: KubeClient): PodList? {
    val workload =
      ResourceTypes.forKind(key.kind)?.let { type ->
        try {
          c.raw(type.path(key.namespace, key.name))
        } catch (e: KubeApiException) {
          if (e.code == 404) return null else throw e
        }
      }
    selector = LabelSelectors.query((workload?.get("spec") as? JsonObject)?.get("selector"))
    return c.listPods(key.namespace, selector)
  }

  /** The label selector [workloadList] last read its pods by. */
  @Volatile private var selector: String? = null

  /** Those of these pods that the workload of [key] owns, since selectors of two workloads can overlap, and that have not ended. */
  private fun List<KubePod>.ofWorkload(): List<KubePod> {
    val ref = WorkloadRef(key.kind, key.namespace, key.name)
    // A Job's pods that ended are what it ran; a pod of another workload that ended is long gone.
    return filter { it.belongsTo(ref) && (key.kind == "Job" || it.status.phase != "Succeeded") }
  }

  /** [choice] picked among the containers, null for All containers ([choose]). */
  fun showContainer(choice: String?) {
    var read = false
    // In one update: a batch of lines delivered meanwhile is kept.
    _state.update { s -> s.choose(choice).also { read = it.second }.first }
    // A history asks the store for the container shown.
    if (_state.value.history) loadHistory(asked = true) else if (read) reload(asked = true)
  }

  /** The previous run of [container] of [pod], from the marker of its restart ([previousOf]). */
  fun openPrevious(pod: String?, container: String?) {
    var opened = false
    _state.update { s -> s.previousOf(pod, container, tagged).also { opened = it != null } ?: s }
    if (opened) reload(asked = true)
  }

  /** Shows what the log store kept, or goes back to the live log, followed; [asked] as for [loadHistory]. */
  fun setHistory(history: Boolean, asked: Boolean = true) {
    if (history) {
      _state.update { it.copy(history = true, follow = false, previous = false, onlyPod = null) }
      loadHistory(asked)
    } else {
      _state.update { it.copy(history = false, follow = true, onlyPod = null, lines = emptyList(), held = emptyList()) }
      reload(asked)
    }
  }

  /** Reads what is shown again after a failure: the history, or the live log and its stream. */
  fun retry() {
    when {
      _state.value.history -> loadHistory(asked = true)
      // The log was never opened (its pods could not be read): it is opened now.
      order.isEmpty() -> open()
      else -> reload(asked = true)
    }
  }

  fun setWindow(window: MetricWindow) {
    _state.update { it.copy(window = window) }
    loadHistory(asked = true)
  }

  /** The choice of the row over the lines: the live log, followed; the previous run; or what the store kept over [window]. */
  fun readRun(run: LogRun, window: MetricWindow = _state.value.window) {
    val s = _state.value
    when (run) {
      LogRun.LIVE -> if (s.history) setHistory(false) else if (s.previous) backToLive()
      LogRun.PREVIOUS ->
        if (s.history || !s.previous) {
          _state.update { if (it.history) it.toPrevious().copy(onlyPod = null, lines = emptyList()) else it.toPrevious() }
          reload(asked = true)
        }
      LogRun.HISTORY -> if (s.history) setWindow(window) else {
        _state.update { it.copy(window = window) }
        setHistory(true)
      }
    }
  }

  /**
   * The history from its newest line again, over the window picked, ending now or where the window
   * ends. [asked] when a
   * person's choice brought it: the page waits for it ([Waiting]), a first read does not.
   */
  private fun loadHistory(asked: Boolean = false) {
    tail.clear()
    arrivals.clear()
    watchJob?.cancel()
    loadJob?.cancel()
    olderJob?.cancel()
    endsJob?.cancel()
    readStreams = emptyList()
    val end = _state.value.window.endAt()
    stored = emptyList()
    before = end
    windowStart = end.minus(_state.value.window.duration)
    _state.update { it.copy(lines = emptyList(), historyPods = emptyList(), loading = true, error = null, older = Older.LOADING, started = emptySet(), heldSince = null, reading = null) }
    loadJob = viewModelScope.launch(waitFor(asked)) { page() }
  }

  /**
   * Asks for the lines before the oldest one shown, as the reader nears it: a history's next page,
   * or [ReadBack.PAGE] more of a live log, paused, or of a previous run.
   */
  fun loadOlder() {
    val s = _state.value
    if (s.older != Older.MORE || s.loading) return
    if (!s.history) {
      if (!s.follow) readOlder(ReadBack.PAGE)
      return
    }
    _state.update { it.copy(older = Older.LOADING) }
    loadJob = viewModelScope.launch { page() }
  }

  /** Asks again for the older lines that could not be read, keeping the lines shown. */
  fun retryOlder() {
    val s = _state.value
    if (s.older != Older.FAILED) return
    _state.update { it.copy(error = null) }
    if (!s.history) {
      readOlder(olderWant)
      return
    }
    _state.update { it.copy(older = Older.LOADING) }
    loadJob = viewModelScope.launch { page() }
  }

  /**
   * Toward the oldest line: a followed log pauses, and the lines before the oldest one shown are
   * read to the start of what the source gives (the node's for a live log or a previous run, the
   * store's window for a history), or until the log holds [ReadBack.MAX_LINES]. Whether lines are
   * read for it.
   */
  fun toOldest(): Boolean {
    _state.update { if (it.follow) it.paused() else it }
    val s = _state.value
    if (s.loading || s.older == Older.START || s.older == Older.CAP) return false
    if (!s.history) return readOlder(ReadBack.MAX_LINES)
    val page = loadJob.takeIf { s.older == Older.LOADING }
    _state.update { it.copy(older = Older.LOADING, error = null) }
    loadJob =
      viewModelScope.launch {
        // A page on its way lands first; the ones before it follow until the window starts or the cap.
        page?.join()
        while (true) {
          _state.update { if (it.older == Older.MORE || it.older == Older.LOADING) it.copy(older = Older.LOADING) else it }
          if (_state.value.older != Older.LOADING) break
          val was = before
          page()
          // A page that read nothing (no cluster, nothing to ask before) ends the loop.
          if (_state.value.older == Older.LOADING && before == was) {
            _state.update { it.copy(older = Older.MORE) }
            break
          }
        }
      }
    return true
  }

  /**
   * Reads [want] lines before the oldest ones shown of the streams read ([readBack]), while the
   * log is paused: lines that came meanwhile wait, so the lines shown are the ones read back
   * from. Following again, or another read, leaves what it read. Whether it reads.
   */
  private fun readOlder(want: Int): Boolean {
    val d = data ?: return false
    val s = _state.value
    olderJob?.cancel()
    olderWant = want
    _state.update { it.copy(older = Older.LOADING, reading = null) }
    val sources = readStreams.map { olderSource(d, it, s.previous) }
    olderJob =
      viewModelScope.launch {
        try {
          val read = withContext(Dispatchers.Default) { readBack(s.lines, s.held, sources, s.started, want, gap = s.dropped) }
          _state.update { now ->
            // A pod that joined meanwhile was not asked: it may have older lines.
            val joined = readStreams.any { r -> sources.none { it.key == r.key } }
            if (now.lines !== s.lines || now.follow) now.copy(older = now.older.kept(cut = false)) else now.copy(lines = read.lines, older = if (joined && read.older == Older.START) Older.MORE else read.older, started = read.started)
          }
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          _state.update { if (it.lines !== s.lines || it.follow) it.copy(older = it.older.kept(cut = false)) else it.copy(older = Older.FAILED, error = app.failure(e)) }
        }
      }
    return true
  }

  /**
   * Reads the lines missing at [marker] in their place, as many as the log holds: a followed log
   * pauses, as its lines stay to be read. Another read back on its way is left for it. Once the
   * node gave all it has of the stream, the log store is asked.
   */
  fun fillHole(marker: LogLine) {
    val d = data ?: return
    val stream = readStreams.firstOrNull { it.pod == marker.source && it.container == marker.container } ?: return
    olderJob?.cancel()
    val was = _state.value
    _state.update { it.fillingHole(marker.seq) }
    val s = _state.value
    val interleaved = readStreams.size > 1 || s.pods.size > 1
    val gap = if (s.store != null && stream.key in s.started) s.lines.gapAt(marker) else null
    if (s.store != null && gap != null) {
      askStore(d, s, stream, marker.seq, gap, s.store, interleaved, was.older.kept(cut = false))
      return
    }
    val source = olderSource(d, stream, previous = false)
    olderJob =
      viewModelScope.launch {
        try {
          val read = withContext(Dispatchers.Default) { readBack(s.lines, s.held, listOf(source), emptySet(), ReadBack.MAX_LINES, gap = s.dropped, holes = true, interleaved = interleaved) }
          _state.update { now -> if (now.lines !== s.lines || now.follow) now.copy(older = now.older.kept(cut = false), reading = null) else now.filled(read, readStreams.map { it.key }) }
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          val failure = app.failure(e)
          _state.update { it.copy(older = it.older.kept(cut = false), reading = if (it.lines !== s.lines || it.follow) null else HoleRead(marker.seq, failure)) }
        }
      }
  }

  /** Reads the [gap] at the marker [seq] of [stream] from the log [store]; [older] is what is past the oldest line of the log [s]. */
  private fun askStore(d: ClusterData, s: LogsUiState, stream: LogStream, seq: Long, gap: Gap, store: String, interleaved: Boolean, older: Older) {
    val subject = LogSubject("Pod", key.namespace, stream.pod, stream.container)
    olderJob =
      viewModelScope.launch {
        try {
          val read = readStored(gap, ReadBack.MAX_LINES - s.lines.size) { start, before -> d.logHistory(subject, start, before) }
          val filled = withContext(Dispatchers.Default) { s.storedIn(seq, gap, read, store, interleaved, older) }
          _state.update { now -> if (now.lines !== s.lines || now.follow) now.copy(older = now.older.kept(cut = false), reading = null) else now.copy(lines = filled.lines, older = filled.older, reading = null, unstored = filled.unstored) }
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          val failure = app.failure(e)
          _state.update { if (it.lines !== s.lines || it.follow) it.copy(older = it.older.kept(cut = false), reading = null) else it.copy(older = older, reading = HoleRead(seq, failure)) }
        }
      }
  }

  /** [stream] read back: its newest lines, as many as asked, of the run shown. */
  private fun olderSource(d: ClusterData, stream: LogStream, previous: Boolean): OlderSource {
    val pod = stream.pod.takeIf { tagged }
    val marks = { l: LogLine -> l.source == stream.pod && (l.container == null || l.container == stream.container) && (l.marker!!.hole || l.marker == LogMarker.Joined || l.marker is LogMarker.Restarted || l.marker is LogMarker.FromStore) }
    return OlderSource(stream.key, mine = { it.marker == null && it.source == pod && it.container == stream.container }, marks = marks) { count ->
      val text = readRunLog(previous) { d.call(Priority.USER) { c -> c.logs(key.namespace, stream.pod, stream.container, previous, count) } }
      SourceRead(withContext(Dispatchers.Default) { LogLine.split(text).map { l -> LogLine.parse(l, pod, container = stream.container) } })
    }
  }

  private suspend fun page() {
    val d = data ?: return
    val s = _state.value
    val until = before ?: return
    val subject = LogSubject(key.kind, key.namespace, key.name, s.shownContainer)
    val newest = stored.isEmpty()
    try {
      val answer = d.logHistory(subject, windowStart, until)
      val (step, lines, pods, containers) =
        withContext(Dispatchers.Default) {
          val step = LogPaging.add(stored, answer)
          val lines = olderOf(step.lines, stored.size, tagged)
          Loaded(step, lines, step.lines.mapNotNull { it.pod }.distinct().sorted(), step.lines.mapNotNull { it.container }.distinct().sorted())
        }
      stored = step.lines
      before = step.before
      _state.update {
        it.copy(
          // The lines on screen stay the same ones: what the reader opened stays open.
          lines = lines + it.lines,
          historyPods = if (tagged) pods else emptyList(),
          // A pod that is gone tells its containers by the lines it left.
          containers = if (it.gone && it.shownContainer == null) containers.map { c -> LogContainer(c, ContainerRole.REGULAR) } else it.containers,
          allContainers = if (it.gone && it.shownContainer == null) containers else it.allContainers,
          loading = false,
          error = null,
          older = if (step.before == null) Older.START else if (step.lines.size >= HISTORY_LINES) Older.CAP else Older.MORE,
        )
      }
      // Apart from the read of the page, which does not wait for it.
      if (newest && s.window.last && s.store != null) endsJob = viewModelScope.launch { markStoreEnds(d, s.store, s.shownContainer) }
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      _state.update { it.copy(loading = false, error = app.failure(e), older = Older.FAILED) }
    }
  }

  /** Says where the store stops for the pods that run, when their own log goes on ([StoreLag]). */
  private suspend fun markStoreEnds(d: ClusterData, store: String, container: String?) {
    val sources =
      order.take(StoreLag.SOURCES).flatMap { pod ->
        val held = lastRead[pod]?.spec?.containers.orEmpty().map { it.name }
        (if (container != null) held.filter { it == container } else held).map { LogStream(pod, it) }
      }
    val marks = StoreLag.marks(sources, stored, tagged, before ?: windowStart, store, Instant.now()) { source, since -> d.call { c -> c.logsFrom(key.namespace, source.pod, source.container, since, StoreLag.BYTES) } }
    if (marks.isNotEmpty()) _state.update { if (it.history) it.copy(lines = LogLine.insertAll(it.lines, marks)) else it }
  }

  private data class Loaded(val step: LogPaging.Step, val lines: List<LogLine>, val pods: List<String>, val containers: List<String>)

  /** From the previous run to the current one, which is live: followed again. */
  private fun backToLive() {
    _state.update { it.toLive(key.pod) }
    reload(asked = true)
  }

  fun setFilter(text: String) = _state.update { it.copy(filter = text) }

  fun onlyPod(pod: String?) {
    val was = _state.value.onlyPod
    _state.update { it.copy(onlyPod = pod) }
    // A previous run was read of the pod shown alone: another, or all of them, are read now.
    if (_state.value.previous && was != null && pod != was) reload(asked = true)
  }

  /** Reads and follows [pod], which is not read yet, in place of the last of the pods read, and shows its lines alone. */
  fun readPod(pod: String) {
    if (pod in _state.value.pods) return onlyPod(pod)
    order = listOf(pod) + (order - pod)
    // Read first, so the cap leaves out the last of the others.
    _state.update { it.copy(pods = listOf(pod) + it.pods, onlyPod = pod) }
    reload(asked = true)
  }

  /**
   * Pauses the live log, or follows it again. Paused, the streams stay open and their lines wait
   * ([LogsUiState.held]); following again shows them, and first opens again the streams that broke.
   */
  fun toggleFollow() {
    if (_state.value.follow) {
      _state.update { it.paused() }
      return
    }
    // Following again keeps the newest lines: a read back on its way, or asked for, is left.
    olderJob?.cancel()
    _state.update { it.followed(MAX_LINES) }
    tail.reopen(all = false)
  }

  /** Opens again the streams that broke, at once: a person asked, or the network came back. */
  fun reconnect() = tail.reopen(all = false)

  /** The screen went to the background: its streams close, and how each stood is kept. */
  fun background() {
    foreground = false
    tail.stop()
  }

  /**
   * The stream of [source] is over: a marker says so in a merged log, of its container when the
   * lines name theirs. A pod deleted leaves a workload's log, with one marker for all its streams;
   * a pod's own log says so in its row.
   */
  private fun left(source: String, end: TailEnd) {
    val stream = LogStream.of(source)
    val byContainer = _state.value.byContainer
    if (!tagged && !byContainer || !tagged && end == TailEnd.Deleted) return
    val at = (end as? TailEnd.Exited)?.at?.plusMillis(SECOND_END) ?: Instant.now()
    if (end != TailEnd.Deleted) {
      // The one pod of a log that tags none: its last row says it.
      if (!byContainer && _state.value.pods.size <= 1) return
      viewModelScope.launch { deliver(listOf(LogMarker.line(stream.pod, LogMarker.Left(end), at, stream.container.takeIf { byContainer }))) }
      return
    }
    // Its lines and chip stay with their color; the row and the count of pods say what streams now. Its
    // other streams that are down (a container that exited) will not hear of the deletion: they go too.
    val gone = tail.states.value.filter { (k, state) -> k == source || LogStream.of(k).pod == stream.pod && state != TailState.Live }.keys
    // Every stream of a pod deleted, followed or not (an init container read whole): the kubelet has none of them now.
    readStreams = readStreams.filter { it.pod != stream.pod }
    for (k in gone) {
      tail.remove(k)
      starts.remove(k)
      waiting.remove(k)
      restarts.remove(k)
      stopsRead.remove(k)
      restartHeld.remove(k)
      revived.remove(k)
    }
    known.removeIf { LogStream.of(it).pod == stream.pod }
    if (!deleted.add(stream.pod)) return
    viewModelScope.launch { deliver(listOf(LogMarker.line(stream.pod, LogMarker.Left(end), at))) }
    order = order - stream.pod
    _state.update { it.copy(allPods = it.allPods - stream.pod) }
  }

  /**
   * Looks at the pods every [WATCH_MS] while the log is live and in the foreground: a pod's own is
   * read each time, a workload's are listed once and watched ([followPods]).
   */
  private fun watchPods() {
    watchJob?.cancel()
    restarts.clear()
    stopsRead.clear()
    restartHeld.clear()
    again.clear()
    revived.clear()
    watchJob = viewModelScope.launch { if (tagged) lookAtWorkload() else lookAtPod() }
  }

  private suspend fun lookAtWorkload() = coroutineScope {
    val held = MutableStateFlow<PodsNow?>(null)
    launch {
      front.collectLatest { shown ->
        held.value = null
        val d = data
        if (shown && d != null) {
          followPods({ d.call(Priority.VISIBLE) { c -> workloadList(c) } }) { version -> flow { emitAll(d.kube().watchPods(key.namespace, selector, version)) } }
            .flowOn(Dispatchers.Default)
            .collect { held.value = it }
        }
      }
    }
    var last: PodsNow? = null
    while (true) {
      delay(WATCH_MS)
      val now = held.value ?: continue
      // Pods no watch keeps current are looked at once: they say nothing new until the next list.
      if (!now.current && now === last) continue
      last = now
      seen(now.pods.ofWorkload())
    }
  }

  private suspend fun lookAtPod() {
    while (true) {
      delay(WATCH_MS)
      val d = data ?: continue
      if (!foreground) continue
      val found =
        try {
          d.call(Priority.VISIBLE) { c -> listOf(c.getPod(key.namespace, key.name)) }
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          if ((e as? KubeApiException)?.code != 404) continue
          emptyList()
        }
      seen(found)
    }
  }

  /** The pods read now: markers for the containers that restarted and the pods that joined, whose streams open. */
  private suspend fun seen(found: List<KubePod>) {
    val markers = ArrayList<LogLine>()
    val byContainer = _state.value.byContainer
    // A pod deleted before its container started has no stream to hear of it: asked for again, its log tells.
    val here = found.filter { it.metadata.deletionTimestamp == null }.mapTo(HashSet()) { it.metadata.name }
    tail.states.value.filter { (source, state) -> state is TailState.Waiting && LogStream.of(source).pod !in here }.keys.forEach(tail::revive)
    for (pod in found) {
      val name = pod.metadata.name
      // A pod's own log goes on with the pod made again under its name; a workload's has it join as any new pod.
      if (madeAgain(lastRead.put(name, pod), pod) && !tagged) {
        again += tail.states.value.keys.filter { LogStream.of(it).pod == name }
        known.removeIf { LogStream.of(it).pod == name && it !in tail.states.value }
        markers += LogMarker.line(name, LogMarker.Joined, podStart(pod) ?: Instant.now())
      }
      for (source in tail.states.value.keys.filter { LogStream.of(it).pod == name }) {
        val container = LogStream.of(source).container
        val status = statusOf(pod, container)
        if (source in waiting) startOf(status)?.let { at -> starts[source] = at.also { waiting.remove(source) } }
        val count = status?.restartCount
        val before = if (count == null) restarts[source] else restarts.put(source, count)
        val state = tail.states.value[source]
        // Its container starts after all, even for a run already over, or never will (an evicted pod): its log is asked for again.
        val wait = if (state is TailState.Waiting) StartWait.of(pod, container) else null
        if (wait != null) tail.waits(source, wait)
        // A restart the count missed (between the load and the first read of the pods): the stream ended with the old container, and a new one runs.
        val another = source in again
        val revive = reopens(state, status, revived[source], another) || state is TailState.Waiting && wait == null
        val ranAgain = revive && state is TailState.Ended && !another
        val stops = tail.stops(source)
        val stopped = stopsRead.put(source, stops) != stops
        val restarted = !another && status != null && (ranAgain || before != null && count != null && count > before)
        // The count can come before the end of the stream of the run that ended: the marker waits one read for it, so it knows that run's last line.
        // A count that went down is another container of the same name (a pod made again): nothing waits for it.
        if (count != null && before != null && count < before) restartHeld.remove(source)
        if (restarted && restartWaits(ranAgain, stopped, source in restartHeld)) {
          restartHeld += source
          before?.let { restarts[source] = it }
        } else if (status != null && restarted) {
          restartHeld.remove(source)
          // Between the old container's last lines and the new one's first.
          val at = restartAt(startOf(status), status.lastState.terminated?.finishedAt?.let(::instant), tail.stoppedAfter(source), Instant.now())
          markers += LogMarker.line(name, LogMarker.Restarted(status.restartCount), at, container.takeIf { byContainer })
          // It has a run before now: the clock offers it, and its marker opens it.
          container?.let { ran -> _state.update { if (ran in it.restarted) it else it.copy(restarted = it.restarted + ran) } }
        }
        // A stream that ended with the container it read opens again on the new one; one that waited for its container (an image still pulling) streams once it runs.
        if (another && status?.state?.running != null) {
          startOf(status)?.let { starts[source] = it }
          again.remove(source)
        }
        if (revive) {
          status?.let { revived[source] = revivedFor(it) }
          tail.revive(source)
        }
      }
    }
    if (found.isNotEmpty() && containersChanged(found)) return
    followStarted(found)
    if (tagged) join(found, markers)
    if (markers.isNotEmpty()) deliver(markers)
  }

  /**
   * The containers offered and read are those of the pods now: a rollout adds, renames or drops
   * one. The one container read, in no pod any more, gives way to what an opening would read once
   * the log is followed. Whether the log is read again for it.
   */
  private fun containersChanged(found: List<KubePod>): Boolean {
    _state.update { it.offering(PodLogs.containers(found), PodLogs.allRead(found)) }
    val s = _state.value
    if (!s.follow || !s.readsGone()) return false
    val now = PodLogs.opening(found, null)
    _state.update { it.copy(all = now.all, container = now.container, onlyContainer = null) }
    reload()
    return true
  }

  /** With All containers, the init containers of the pods followed that started since the last look are read too, while streams are left. */
  private fun followStarted(found: List<KubePod>) {
    val s = _state.value
    if (!s.all || s.history || s.previous) return
    var open = tail.states.value.values.count { it !is TailState.Ended }
    for (pod in found) {
      if (pod.metadata.name !in s.pods || pod.metadata.name in deleted || pod.metadata.deletionTimestamp != null) continue
      for (stream in LogStreams.started(pod, s.allContainers, known)) {
        if (open >= PodLogs.MAX_STREAMS) return
        open++
        known += stream.key
        (startOf(statusOf(pod, stream.container)) ?: readFrom(pod))?.let { starts[stream.key] = it }
        readStreams = readStreams + stream
        _state.update { it.unstarted(listOf(stream.key)) }
        tail.add(stream.key)
      }
    }
  }

  /** The pods of [found] that take the free slots join the log, with a marker each in [markers]; the ones gone leave the pods of the workload. */
  private fun join(found: List<KubePod>, markers: MutableList<LogLine>) {
    val s = _state.value
    val names = found.mapTo(HashSet()) { it.metadata.name }
    val states = tail.states.value.entries.groupBy({ LogStream.of(it.key).pod }, { it.value })
    // One that ended and that the workload no longer has holds no slot.
    val busy = s.pods.filterTo(HashSet()) { it !in deleted && (it in names || states[it].orEmpty().any { state -> state !is TailState.Ended }) }
    val joining = LogStreams.joining(found, busy, streams = busy.sumOf { states[it].orEmpty().size }, containers = if (s.all) s.allContainers else listOf(s.container), all = s.all)
    val present = found.filter { it.metadata.deletionTimestamp == null }.mapTo(HashSet()) { it.metadata.name } + busy
    order = order.filter { it in present } + (present - order.toSet()).sorted()
    for ((pod, streams) in joining.pods) {
      val name = pod.metadata.name
      // A pod of the same name as one deleted (a StatefulSet's) is a new one.
      deleted.remove(name)
      val at = podStart(pod) ?: Instant.now()
      streams.forEach { starts[it.key] = readFrom(pod) ?: at }
      // A pod that joins is read from its start, as many lines as its share: one that ran for long has older ones.
      readStreams = readStreams + streams
      // The init containers that ended well before it joined stay unread.
      known += LogStreams.of(pod, s.allContainers, all = true).first.map { it.key }
      // Appended, not sorted in: the pods already shown keep their colors.
      _state.update { it.unstarted(streams.map { j -> j.key }).copy(pods = if (name in it.pods) it.pods else it.pods + name) }
      markers += LogMarker.line(name, LogMarker.Joined, at)
      streams.forEach { tail.add(it.key) }
    }
    _state.update { it.copy(allPods = present.sorted(), streamCapped = joining.capped) }
  }

  /** The screen is back: the streams open again from their last line shown, still followed if they were. */
  fun foreground() {
    foreground = true
    tail.reopen(all = true)
  }

  /** The lines of the pods, containers and run picked, read again; [asked] as for [loadHistory]. */
  private fun reload(asked: Boolean = false) {
    tail.clear()
    arrivals.clear()
    watchJob?.cancel()
    // A load still on its way reads another container or run: its lines must not land after this one's.
    loadJob?.cancel()
    val d = data ?: return
    // Held lines shown while the pods were never read: a pick opens the log, there is nothing to read again yet.
    if (lastRead.isEmpty()) {
      open()
      return
    }
    // A pod deleted while followed keeps its chip and color until the log is read again; the pods read stay, as many as the cap holds.
    val candidates = LogStreams.readOrder(_state.value.pods, deleted, order).mapNotNull { lastRead[it] }
    val s0 = _state.value
    val plan = LogStreams.plan(candidates, if (s0.all) s0.allContainers else listOf(s0.container), s0.all)
    olderJob?.cancel()
    readStreams = emptyList()
    _state.update { it.copy(pods = plan.pods.sorted(), streamCapped = plan.pods.size < minOf(candidates.size, PodLogs.MAX_FOLLOWED), loading = true, error = null, older = Older.MORE, started = emptySet(), reading = null) }
    val s = _state.value
    // A previous run is read of the containers that ran before, of the pod shown alone when there is one: the kubelet keeps one run before each.
    val streams = if (s.previous) plan.read.filter { (it.container == null || it.container in s.restarted) && (s.onlyPod == null || it.pod == s.onlyPod) } else plan.read
    loadJob = viewModelScope.launch(waitFor(asked)) {
      try {
        // As many lines a stream as the screen keeps of them all: a stream whose lines were all cut would read its whole run again when it opens.
        val tailLines = LogOpening.tailOf(streams.size)
        val results =
          coroutineScope {
            streams.map { stream ->
              async {
                runCatching {
                  val text = readRunLog(s.previous) { d.call(Priority.USER) { c -> c.logs(key.namespace, stream.pod, stream.container, s.previous, tailLines) } }
                  withContext(Dispatchers.Default) { LogLine.split(text).map { l -> LogLine.parse(l, stream.pod.takeIf { tagged }, container = stream.container) } }
                }
              }
            }.awaitAll()
          }
        // A container without a previous run (or not started yet) is skipped while others have lines.
        val ok = results.mapNotNull { it.getOrNull() }
        val starting = !s.previous && streams.isNotEmpty() && streams.zip(results).all { (stream, result) -> notStarted(stream, result.exceptionOrNull()) }
        if (ok.isEmpty() && !starting) throw results.firstOrNull()?.exceptionOrNull() ?: TxtException(txt(R.string.logs_unavailable))
        val merged = withContext(Dispatchers.Default) { LogLine.merge(ok).takeLast(MAX_LINES) }
        // A stream whose log was read follows on from its container's start until it has a line; one not
        // started yet from its pod's start, before any run of its container, as an attempt can come
        // after the container started and before a read of the pods says so.
        starts.clear()
        waiting.clear()
        known.clear()
        known += plan.read.map { it.key }
        openedOnce.clear()
        streams.zip(results).forEach { (stream, result) ->
          val read = lastRead[stream.pod]
          val status = read?.let { statusOf(it, stream.container) }
          val start = startOf(status)
          if (result.isSuccess && start != null) {
            starts[stream.key] = start
          } else if (status?.state?.running == null) {
            waiting += stream.key
            read?.let(::readFrom)?.let { starts[stream.key] = it }
          }
        }
        // A stream read whole (fewer lines than asked) is shown from the oldest line the node gives.
        val read = streams.zip(results).filter { it.second.isSuccess }
        val started = read.filter { (_, r) -> r.getOrThrow().size < tailLines }.mapTo(HashSet()) { it.first.key }
        readStreams = read.map { it.first }
        _state.update { it.copy(lines = merged, held = emptyList(), dropped = 0, heldSince = null, loading = false, started = started, older = if (readStreams.all { s -> s.key in started }) Older.START else Older.MORE) }
        // A previous run has nothing more to come; the current one streams, paused or not.
        if (!s.previous) {
          tail.start(plan.followed.map { it.key })
          watchPods()
        }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.update { it.copy(lines = emptyList(), loading = false, error = app.failure(e)) }
      }
    }
  }

  /** Whether the log of [stream] was refused ([error]) because its container has not started: it is waited for, not told as a failure. */
  private fun notStarted(stream: LogStream, error: Throwable?): Boolean =
    (error as? KubeApiException)?.code == 400 && lastRead[stream.pod]?.let { StartWait.of(it, stream.container) } != null

  /** The lines of [source]'s stream on screen or waiting, which it follows on from when it first opens. */
  private fun shownOf(source: String): List<LogLine> {
    val s = _state.value
    val stream = LogStream.of(source)
    val pod = stream.pod.takeIf { tagged }
    return (s.lines + s.held).filter { it.source == pod && it.container == stream.container && it.marker == null }
  }

  /** Whether the container of [source] started after [at], or in its second: the lines before are another run's. */
  private suspend fun ranSince(source: String, at: Instant): Boolean {
    val d = data ?: return false
    val stream = LogStream.of(source)
    val pod =
      try {
        withTimeoutOrNull(END_CHECK_MS) { d.call(Priority.VISIBLE) { it.getPod(key.namespace, stream.pod) } }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
    return pod?.let { startOf(statusOf(it, stream.container)) }?.isBefore(at.truncatedTo(ChronoUnit.SECONDS)) == false
  }

  /** The most lines a stream asks for of those written before it opens: its share of what the log keeps, as a first read's. */
  private fun mostMissed(): Int = LogOpening.tailOf(tail.states.value.size)

  /** The live stream of [source] from [since] (from now without), its lines parsed off the main thread; [answered] when the server took it. */
  private fun openStream(source: String, since: Instant?, answered: () -> Unit): Flow<LogLine> {
    val stream = LogStream.of(source)
    val most = mostMissed()
    if (!openedOnce.add(source) && !tail.followsOn(source)) _state.update { it.unstarted(listOf(source)) }
    return flow {
      // A followed stream holds its connection open, so it does not take a turn in the queue.
      val c = (data ?: refuse(txt(R.string.error_no_cluster))).kube()
      // From its last line shown, else its start; from now without either.
      emitAll(c.followLogs(key.namespace, stream.pod, stream.container, tailLines = most, since = since, answered = answered).map { raw -> LogLine.parse(raw, stream.pod.takeIf { tagged }, container = stream.container) })
    }.flowOn(Dispatchers.Default)
  }

  /** Why [source]'s stream stopped, as its pod says: the pod is gone, its container stopped, or has not started. Null when it may open again at once. */
  private suspend fun podEnd(source: String): TailStop? {
    val d = data ?: return null
    val stream = LogStream.of(source)
    val found =
      try {
        d.call(Priority.VISIBLE) { it.getPod(key.namespace, stream.pod) }
      } catch (e: KubeApiException) {
        if (e.code == 404) return TailEnd.Deleted
        throw e
      }
    if (found.metadata.deletionTimestamp != null) return TailEnd.Deleted
    val status = statusOf(found, stream.container)
    if (status?.state?.running != null) return null
    val stopped = status?.state?.terminated ?: status?.lastState?.terminated ?: return StartWait.of(found, stream.container)
    return TailEnd.Exited(stopped.exitCode, stopped.finishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() })
  }

  /** The status of [container] in [pod], init, sidecar and debug ones included. */
  private fun statusOf(pod: KubePod, container: String?): ContainerStatus? =
    (pod.status.containerStatuses + pod.status.initContainerStatuses + pod.status.ephemeralContainerStatuses).firstOrNull { it.name == container }

  /** When [pod] started, else when it was made: where it joined the log. */
  private fun podStart(pod: KubePod): Instant? = (pod.status.startTime ?: pod.metadata.creationTimestamp)?.let(::instant)

  /**
   * Where to read [pod]'s log from before its container runs: its start, else a minute before it
   * was made, as that is the API server's clock and the log's is its node's. Any time before the
   * run reads the same lines.
   */
  private fun readFrom(pod: KubePod): Instant? = pod.status.startTime?.let(::instant) ?: pod.metadata.creationTimestamp?.let(::instant)?.minusSeconds(60)

  /** When the container of [status] started its run now, if it runs. */
  private fun startOf(status: ContainerStatus?): Instant? = status?.state?.running?.startedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** A batch of live lines: in place on screen while followed, else waiting until the log is followed again. */
  private suspend fun deliver(batch: List<LogLine>) =
    withContext(Dispatchers.Default) {
      _state.update { it.received(batch, MAX_LINES) }
      arrivals.take(batch, SystemClock.uptimeMillis(), _state.value.follow)
    }

  private companion object {
    /** What a load runs under: a person's choice is waited for by the page, a first read is not. */
    fun waitFor(asked: Boolean): CoroutineContext = if (asked) Waiting(Wait.PERSON) else EmptyCoroutineContext

    const val MAX_LINES = LogOpening.MAX_LINES

    /** How often the pods of a live log are read again, for the ones that join, leave or restart. */
    const val WATCH_MS = 5_000L

    /** How long the read that tells whether a pod's stream ended may take before it is opened again anyway. */
    const val END_CHECK_MS = 5_000L

    /** How many lines a history holds on screen: ten pages. */
    const val HISTORY_LINES = 5_000
  }
}
