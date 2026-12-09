package casa.nerds.lookout.ui.logs

import android.os.SystemClock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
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
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.navigation.OwnerLink
import casa.nerds.lookout.navigation.Owners
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.IntegrationKind
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import casa.nerds.lookout.navigation.ownerChain
import casa.nerds.lookout.kube.WorkloadRef
import java.time.Instant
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
 * One log line; [source] is the pod it came from when several are merged, [severe] a level the
 * line carries (kernel err, klog E) that the text alone would not show.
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
  /**
   * Which line this is, unique in the process: a list keys its rows on it, so a row keeps its
   * state as lines come. Kept by [copy] (a line read apart is the same line), left out of [equals]
   * (a line a stream sends again is the same as the one shown).
   */
  val seq: Long = SEQ.incrementAndGet(),
) {
  override fun equals(other: Any?): Boolean =
    this === other ||
      other is LogLine && time == other.time && text == other.text && instant == other.instant && source == other.source && severe == other.severe && level == other.level && fields == other.fields && marker == other.marker

  override fun hashCode(): Int = java.util.Objects.hash(time, text, instant, source, severe, level, fields, marker)

  /** Worked out once, where the line is made: a list asks every line at each pass. */
  val isError: Boolean = severe || ERROR.containsMatchIn(text)

  /** The fields as one line, `key=value key=value`. */
  val fieldText: String = if (fields.isEmpty()) "" else fields.joinToString(" ") { (k, v) -> "$k=$v" }

  /** What a filter or a copy sees: the message and its fields. */
  val fullText: String
    get() = if (fields.isEmpty()) text else "$text $fieldText".trim()

  companion object {
    private val SEQ = java.util.concurrent.atomic.AtomicLong()

    private val ERROR = Regex("""\b(error|fatal|panic|exception|traceback)\b""", RegexOption.IGNORE_CASE)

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
      if (line.fields.isEmpty()) return LogLine(time, line.text, line.time, source)
      val read = StructuredLog.ofFields(line.text, line.fields)
      return LogLine(time, line.text, line.time, source, severe = read.severe, level = read.level, fields = read.fields)
    }

    /** Talos runs on UTC: a wall-clock time from its logs, for today, on the phone's clock. */
    private fun utcClock(hms: String): String =
      runCatching { clock(java.time.LocalDate.now(java.time.ZoneOffset.UTC).atTime(java.time.LocalTime.parse(hms)).toInstant(java.time.ZoneOffset.UTC)) }.getOrDefault(hms)

    /**
     * Splits the RFC 3339 timestamp the API adds with timestamps=true. Its time carries the day
     * when that is not [today]: the last lines of a quiet container can be days old.
     */
    fun parse(raw: String, source: String? = null, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), today: java.time.LocalDate = java.time.LocalDate.now(zone)): LogLine {
      val space = raw.indexOf(' ')
      val head = if (space > 0) raw.substring(0, space) else ""
      if (head.length < 20 || head[4] != '-' || head[10] != 'T') return LogLine(null, raw, source = source)
      val instant = runCatching { Instant.parse(head) }.getOrNull()
      return LogLine(instant?.let { dated(it, zone, today) } ?: head.substring(11, 19), raw.substring(space + 1), instant, source)
    }

    /**
     * [lines] with [line] placed after the last line not later than it. Followed pods catch up
     * at once, so a line can arrive after newer lines of another pod.
     */
    fun insert(lines: List<LogLine>, line: LogLine): List<LogLine> {
      val at = line.instant ?: return lines + line
      var i = lines.size
      while (i > 0 && (lines[i - 1].instant ?: Instant.MIN) > at) i--
      return if (i == lines.size) lines + line else lines.subList(0, i) + line + lines.subList(i, lines.size)
    }

    private val DMESG = Regex("""^(\w+):\s+(\w+): \[(\d{4}-\d\d-\d\dT(\d\d:\d\d:\d\d)[^\]]*)\]: (.*)$""")
    private val SEVERE_KERNEL = setOf("emerg", "alert", "crit", "err")
    private val GO_LOG = Regex("""^(\d{4}/\d\d/\d\d (\d\d:\d\d:\d\d)(?:\.\d+)?) (.*)$""")
    private val KLOG = Regex("""^([IWEF])(\d{4} (\d\d:\d\d:\d\d)\.\d+)\s+\d+ (.*)$""")
    private val JSON_TS = Regex(""""ts":"(\d{4}-\d\d-\d\dT[^"]+)"""")
    private val JSON_LEVEL = Regex(""""level":"(error|fatal|panic|dpanic)"""")

    /**
     * A kernel message as Talos sends it: `kern:    err: [2026-12-04T10:00:05.1Z]: text`. The
     * kernel buffer goes back to the boot, so its time carries the day when that is not [today].
     */
    fun parseDmesg(raw: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), today: java.time.LocalDate = java.time.LocalDate.now(zone)): LogLine {
      val m = DMESG.find(raw) ?: return LogLine(null, raw)
      val (facility, level, stamp, hms, text) = m.destructured
      val instant = runCatching { Instant.parse(stamp) }.getOrNull()
      return LogLine(instant?.let { dated(it, zone, today) } ?: hms, "$facility.$level  $text", instant, severe = level in SEVERE_KERNEL)
    }

    /** A Talos service log line, in whichever format the service writes: RFC 3339, Go log, klog or JSON. */
    fun parseService(raw: String): LogLine {
      parse(raw).takeIf { it.time != null }?.let { return it }
      GO_LOG.find(raw)?.let { return LogLine(utcClock(it.groupValues[2]), it.groupValues[3], stamp = it.groupValues[1]) }
      KLOG.find(raw)?.let { return LogLine(utcClock(it.groupValues[3]), it.groupValues[4], severe = it.groupValues[1] == "E" || it.groupValues[1] == "F", stamp = it.groupValues[2]) }
      JSON_TS.find(raw)?.let { m ->
        val time = runCatching { clock(Instant.parse(m.groupValues[1])) }.getOrElse { m.groupValues[1].drop(11).take(8) }
        return LogLine(time, raw, severe = JSON_LEVEL.containsMatchIn(raw))
      }
      return LogLine(null, raw)
    }

    /** Lines matching [filter], as a regex when it is one, else as plain text. */
    fun filter(lines: List<LogLine>, filter: String): List<LogLine> {
      if (filter.isBlank()) return lines
      val regex = runCatching { Regex(filter, RegexOption.IGNORE_CASE) }.getOrNull()
      return lines.filter { if (regex != null) regex.containsMatchIn(it.fullText) else it.fullText.contains(filter, ignoreCase = true) }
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
  /** The pods whose logs are read and followed, at most [PodLogs.MAX_FOLLOWED] of [allPods]. */
  val pods: List<String> = emptyList(),
  /** Every pod of the log's pod or workload that has not ended. */
  val allPods: List<String> = emptyList(),
  val onlyPod: String? = null,
  /** Every container of the pods, init, sidecar and debug ones included, each marked by what it is to its pod. */
  val containers: List<LogContainer> = emptyList(),
  /** Containers that restarted at least once, in any of the pods, init ones included: only they have a previous run. */
  val restarted: Set<String> = emptySet(),
  val container: String? = null,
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
  val older: Older = Older.MORE,
  /** What the log belongs to, each a link: its workload (the pod itself when it has none), then who owns that. */
  val belongs: List<OwnerLink> = emptyList(),
) {
  /** The lines of the pod picked, before the text filter. */
  val fromPod: List<LogLine>
    get() = if (onlyPod == null) lines else lines.filter { it.source == onlyPod }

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

/** Followed again: the lines that waited show in their place, at most [max]. */
internal fun LogsUiState.followed(max: Int): LogsUiState = copy(follow = true, lines = held.fold(lines) { acc, line -> LogLine.insert(acc, line) }.takeLast(max), held = emptyList())

/** A batch of live lines: in place while followed, else waiting. It never changes whether the log is followed. */
internal fun LogsUiState.received(batch: List<LogLine>, max: Int): LogsUiState =
  if (follow) copy(lines = batch.fold(lines) { acc, line -> LogLine.insert(acc, line) }.takeLast(max)) else copy(held = (held + batch).takeLast(max))

/** The pods a log is read again from: [pods] without the [deleted] ones, else the first of [order] when none is left. */
internal fun readAgain(pods: List<String>, deleted: Set<String>, order: List<String>, max: Int): List<String> = (pods - deleted).ifEmpty { order.take(max).sorted() }

/**
 * Whether the stream of a pod that [state] tells of opens again, now that its container stands as
 * [status], running: the stream ended with a container that exited (this one is its restart), or
 * failed (the container was not started yet while it was tried). Once per start of the container:
 * [revivedFor] is the start it was opened again for last ([revivedFor] of its status then).
 */
internal fun reopens(state: TailState?, status: ContainerStatus?, revivedFor: String?): Boolean {
  if (status?.state?.running == null) return false
  val down = state is TailState.Failed || state is TailState.Ended && state.end is TailEnd.Exited
  return down && revivedFor != revivedFor(status)
}

/** The start of [status]'s container a stream is opened again for: its time, or one mark for a container that does not tell it. */
internal fun revivedFor(status: ContainerStatus): String = status.state.running?.startedAt ?: "?"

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
 * Shows the last lines of one container, the current or the previous run, and can follow it.
 * For a workload, the same container of each of its pods, merged by time. With a log store in
 * the cluster, it also shows what the store kept, a page at a time from the newest line back,
 * which is all there is of a pod that is gone.
 */
class LogsViewModel(private val app: LookoutApplication, private val key: LogsKey, page: PageReads? = null) : ViewModel(pageScope(page)) {

  // The current run follows from the start; a previous run has nothing more to come.
  private val _state =
    MutableStateFlow(
      LogsUiState(
        container = key.container,
        previous = key.previous,
        follow = !key.previous,
        // The logs of a workload belong to it from the start; a pod's wait for the read that names its workload.
        belongs = if (key.kind == "Pod") emptyList() else ownerChain(WorkloadRef(key.kind, key.namespace, key.name), null),
      )
    )
  val state: StateFlow<LogsUiState> = _state.asStateFlow()
  private var loadJob: Job? = null

  /** The live streams of the pods read, one each, kept open by themselves. */
  private val tail =
    LiveTail(
      viewModelScope,
      open = ::openStream,
      // A stream the network broke says nothing of its pod; one that closed, or that the API server refused, may have ended with it.
      ended = { pod, broke -> if (broke is IOException && broke !is KubeApiException) null else withTimeoutOrNull(END_CHECK_MS) { podEnd(pod) } },
      describe = app::failure,
      shown = ::shownOf,
      deliver = ::deliver,
      onEnd = ::left,
      startOf = { starts[it] },
    )

  /** A workload's lines name their pod, so pods can come and go while it is followed; a pod's log is its own. */
  private val tagged = key.kind != "Pod"

  /** Reads the pods again while the log is live, for the ones that join, leave or restart. */
  private var watchJob: Job? = null

  /** The restarts of the container read, by pod, as last seen. */
  private val restarts = HashMap<String, Int>()

  /** The pods deleted while the log was followed, left out of the pods read when it is read again. */
  private val deleted = HashSet<String>()

  /** The container start each pod's stream was last opened again for, after it failed or ended. */
  private val revived = HashMap<String, String>()

  /**
   * Where the stream of each pod read starts while it has no line to follow on from: its
   * container's start, else the pod's (one that joined, or not started at the load), so the lines
   * written before its stream opened, or while it was down, are read.
   */
  private val starts = HashMap<String, Instant>()

  /** The pods read whose container had not started at the load: their container's start replaces the pod's once it runs. */
  private val waiting = HashSet<String>()

  /** Each pod as last read. */
  private val lastRead = HashMap<String, KubePod>()

  /** How the stream of each pod read stands; empty while nothing streams (a history, a previous run). */
  val tailStates: StateFlow<Map<String, TailState>> = tail.states
  val reconnected: StateFlow<Reconnected?> = tail.reconnected
  val lastLineAt: StateFlow<Instant?> = tail.lastLineAt

  private val arrivals = Arrivals()

  /** The last batch of live lines that came while followed, for its brief tint; none since a batch that gets no tint. */
  val arrival: StateFlow<Arrival?> = arrivals.current

  /** Whether the screen is in the foreground: streams are opened again only then. */
  private var foreground = true

  /** Every pod by name, in the order they are taken to be read: the ones a person picked, then [PodLogs.followed]'s. */
  private var order: List<String> = emptyList()
  private var data: ClusterData? = null

  /** The lines of the history shown as the store answered them, newest first, and the time to ask the next page before. */
  private var stored: List<StoredLine> = emptyList()
  private var before: Instant? = null
  private var windowStart: Instant = Instant.EPOCH

  init {
    // Another network (or none, or one again): the streams open again on it; one left on the old network may hang without failing.
    viewModelScope.launch { app.defaultNetwork.drop(1).collect { if (foreground) tail.reopen(all = true, force = true) } }
    viewModelScope.launch {
      try {
        val d = app.currentData() ?: refuse(txt(R.string.error_no_cluster))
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
          // Nothing runs to read a log from: what the store kept is all there is.
          _state.update { it.copy(gone = true, history = true, follow = false, previous = false) }
          loadHistory()
          return@launch
        }
        pods.forEach { lastRead[it.metadata.name] = it }
        val workload = if (key.kind == "Pod") pods.first().workload else WorkloadRef(key.kind, key.namespace, key.name)
        if (key.kind == "Pod") _state.update { it.copy(belongs = ownerChain(workload, null)) }
        // Who owns the workload comes after, from a read of its own: the log does not wait for it.
        launch { ownerOf(d, workload)?.let { owner -> _state.update { it.copy(belongs = ownerChain(workload, owner)) } } }
        val containers = PodLogs.containers(pods)
        val pick = key.container ?: PodLogs.pick(pods) ?: containers.firstOrNull()?.name
        val restarted = PodLogs.restarted(pods)
        // A run before the current one is read only where there was one.
        val previous = key.previous && pick in restarted
        order = PodLogs.followed(pods, max = pods.size).map { it.metadata.name }
        _state.update { it.copy(pods = order.take(PodLogs.MAX_FOLLOWED).sorted(), allPods = order.sorted(), containers = containers, container = pick, restarted = restarted, previous = previous, follow = !previous) }
        if (key.history && store != null) setHistory(true, asked = false) else reload()
      } catch (e: Exception) {
        _state.update { it.copy(loading = false, error = app.failure(e)) }
      }
    }
  }

  /**
   * The pods of the workload of [key] that have not ended. They are listed by the workload's
   * label selector, then kept by owner, since selectors of two workloads can overlap; a kind with
   * no selector to read lists its namespace. None when the workload is gone.
   */
  private suspend fun workloadPods(c: KubeClient): List<KubePod> {
    val workload =
      ResourceTypes.forKind(key.kind)?.let { type ->
        try {
          c.raw(type.path(key.namespace, key.name))
        } catch (e: KubeApiException) {
          if (e.code == 404) return emptyList() else throw e
        }
      }
    val selector = LabelSelectors.query((workload?.get("spec") as? JsonObject)?.get("selector"))
    return c.listPods(key.namespace, selector).items.filter { it.workload == WorkloadRef(key.kind, key.namespace, key.name) && it.status.phase != "Succeeded" }
  }

  /**
   * The Argo CD app, Flux object or Helm release that owns [workload], from its labels and
   * annotations; null when nothing does, or when it cannot be read: the log names the workload alone.
   */
  private suspend fun ownerOf(d: ClusterData, workload: WorkloadRef): Owner? =
    try {
      val type = ResourceTypes.forKind(workload.kind) ?: return null
      val meta = d.call(Priority.USER) { it.raw(type.path(workload.namespace, workload.name)) }["metadata"] as? JsonObject
      fun strings(field: String) = (meta?.get(field) as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }
      val labels = strings("labels")
      val annotations = strings("annotations")
      val argo = Owners.argoApp(labels, annotations)
      val flux = Owners.flux(labels)
      val argoOn = app.integrations.active(IntegrationKind.ARGO_CD) != null
      val apps = if (argo != null && argoOn) d.argoApps.last.value.value ?: d.argoApps.current() else null
      // The release is read only when nothing else owns the workload, and linked only while Helm stores it.
      val helm =
        Helm.managing(annotations)
          ?.takeIf { argo == null && flux == null && app.integrations.active(IntegrationKind.HELM) != null }
          ?.let { (namespace, name) -> HelmReleaseKey(namespace, name).takeIf { Helm.stores(d.helmReleases.last.value.value ?: d.helmReleases.current(), namespace, name) } }
      Owners.of(argo, argoOn, apps, flux, app.integrations.active(IntegrationKind.FLUX) != null, helm)
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (_: Exception) {
      null
    }

  fun pickContainer(name: String) {
    if (_state.value.history) {
      // A second tap takes the choice back: a pod that is gone has every container's lines to show.
      _state.update { it.copy(container = name.takeIf { n -> n != it.container || !it.gone }) }
      loadHistory(asked = true)
      return
    }
    // A container that never restarted has no previous run: back to the current one.
    _state.update { it.copy(container = name, previous = it.previous && name in it.restarted, follow = if (it.previous && name !in it.restarted) true else it.follow) }
    reload(asked = true)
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
  fun retry() = if (_state.value.history) loadHistory(asked = true) else reload(asked = true)

  fun setWindow(window: MetricWindow) {
    _state.update { it.copy(window = window) }
    loadHistory(asked = true)
  }

  /**
   * The history from its newest line again, over the window picked, ending now. [asked] when a
   * person's choice brought it: the page waits for it ([Waiting]), a first read does not.
   */
  private fun loadHistory(asked: Boolean = false) {
    tail.clear()
    arrivals.clear()
    watchJob?.cancel()
    loadJob?.cancel()
    val now = Instant.now()
    stored = emptyList()
    before = now
    windowStart = now.minus(_state.value.window.duration)
    _state.update { it.copy(lines = emptyList(), historyPods = emptyList(), loading = true, error = null, older = Older.LOADING) }
    loadJob = viewModelScope.launch(waitFor(asked)) { page() }
  }

  /** Asks for the page before the oldest line shown; the pane calls it as its reader nears that line. */
  fun loadOlder() {
    if (!_state.value.history || _state.value.older != Older.MORE) return
    _state.update { it.copy(older = Older.LOADING) }
    loadJob = viewModelScope.launch { page() }
  }

  private suspend fun page() {
    val d = data ?: return
    val s = _state.value
    val until = before ?: return
    val subject = LogSubject(key.kind, key.namespace, key.name, s.container)
    try {
      val answer = d.logHistory(subject, windowStart, until)
      val (step, lines, pods, containers) =
        withContext(Dispatchers.Default) {
          val step = LogPaging.add(stored, answer)
          // Oldest first, as the pane lays a log out.
          val lines = step.lines.asReversed().map { LogLine.stored(it, tagged) }
          Loaded(step, lines, step.lines.mapNotNull { it.pod }.distinct().sorted(), step.lines.mapNotNull { it.container }.distinct().sorted())
        }
      stored = step.lines
      before = step.before
      _state.update {
        it.copy(
          lines = lines,
          historyPods = if (tagged) pods else emptyList(),
          // A pod that is gone tells its containers by the lines it left.
          containers = if (it.gone && it.container == null) containers.map { c -> LogContainer(c, ContainerRole.REGULAR) } else it.containers,
          loading = false,
          older = if (step.before == null) Older.START else if (step.lines.size >= HISTORY_LINES) Older.CAP else Older.MORE,
        )
      }
    } catch (e: kotlinx.coroutines.CancellationException) {
      throw e
    } catch (e: Exception) {
      _state.update { it.copy(loading = false, error = app.failure(e), older = Older.FAILED) }
    }
  }

  private data class Loaded(val step: LogPaging.Step, val lines: List<LogLine>, val pods: List<String>, val containers: List<String>)

  fun setPrevious(previous: Boolean) {
    // The current run is live: leaving the previous one follows it again.
    _state.update { it.copy(previous = previous, follow = !previous, held = emptyList()) }
    reload(asked = true)
  }

  fun setFilter(text: String) = _state.update { it.copy(filter = text) }

  fun onlyPod(pod: String?) = _state.update { it.copy(onlyPod = pod) }

  /** Reads and follows [pod], which is not read yet, in place of the last of the pods read, and shows its lines alone. */
  fun readPod(pod: String) {
    if (pod in _state.value.pods) return onlyPod(pod)
    order = listOf(pod) + (order - pod)
    _state.update { it.copy(pods = order.take(PodLogs.MAX_FOLLOWED).sorted(), onlyPod = pod) }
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

  /** [pod]'s stream is over: a marker says so in a merged log, and a pod deleted leaves it. */
  private fun left(pod: String, end: TailEnd) {
    if (!tagged) return
    viewModelScope.launch { deliver(listOf(LogMarker.line(pod, LogMarker.Left(end), (end as? TailEnd.Exited)?.at?.plusMillis(SECOND_END) ?: Instant.now()))) }
    // Its lines and chip stay with their color; the row and the count of pods say what streams now.
    if (end == TailEnd.Deleted) {
      tail.remove(pod)
      starts.remove(pod)
      waiting.remove(pod)
      deleted += pod
      order = order - pod
      _state.update { it.copy(allPods = it.allPods - pod) }
    }
  }

  /**
   * [time], a status time the API server gives to the second, as the end of that second: a marker
   * at it comes after the lines its pod wrote within it, which carry their nanoseconds.
   */
  private fun endOfSecond(time: String): Instant? = runCatching { Instant.parse(time).plusMillis(SECOND_END) }.getOrNull()

  /** Reads the pods every [WATCH_MS] while the log is live and in the foreground. */
  private fun watchPods() {
    watchJob?.cancel()
    restarts.clear()
    revived.clear()
    watchJob =
      viewModelScope.launch {
        while (true) {
          delay(WATCH_MS)
          val d = data ?: continue
          if (!foreground) continue
          val found =
            try {
              d.call(Priority.VISIBLE) { c -> if (tagged) workloadPods(c) else listOf(c.getPod(key.namespace, key.name)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
              throw e
            } catch (_: Exception) {
              continue
            }
          seen(found)
        }
      }
  }

  /** The pods read now: markers for the containers that restarted and the pods that joined, whose streams open. */
  private suspend fun seen(found: List<KubePod>) {
    val container = _state.value.container
    val markers = ArrayList<LogLine>()
    for (pod in found) {
      val name = pod.metadata.name
      lastRead[name] = pod
      val status = statusOf(pod, container)
      if (name in waiting) startOf(status)?.let { at -> starts[name] = at.also { waiting.remove(name) } }
      val count = status?.restartCount
      val before = if (count == null) restarts[name] else restarts.put(name, count)
      val state = tail.states.value[name]
      val read = name in _state.value.pods
      // A restart the count missed (between the load and the first read of the pods): the stream ended with the old container, and a new one runs.
      val revive = read && reopens(state, status, revived[name])
      val ranAgain = revive && state is TailState.Ended
      if (read && status != null && (ranAgain || before != null && count != null && count > before)) {
        // Between the old container's last lines and the new one's first: the start of the second it started, else the end of the one the old one stopped.
        val at = startOf(status) ?: status.lastState.terminated?.finishedAt?.let(::endOfSecond) ?: Instant.now()
        markers += LogMarker.line(name, LogMarker.Restarted(status.restartCount), at)
      }
      // A stream that ended with the container it read opens again on the new one; one that failed before its container ran (an image still pulling) streams once it runs.
      if (revive && status != null) {
        revived[name] = revivedFor(status)
        tail.revive(name)
      }
      val s = _state.value
      if (!tagged || pod.metadata.deletionTimestamp != null || name in s.allPods) continue
      order = order + name
      // A pod of the same name as one deleted (a StatefulSet's) is a new one, and takes no slot of its own until it is followed.
      val followed = s.pods.count { it !in deleted }
      val returning = deleted.remove(name)
      if (followed < PodLogs.MAX_FOLLOWED) {
        val at = podStart(pod) ?: Instant.now()
        starts[name] = readFrom(pod) ?: at
        // Appended, not sorted in: the pods already shown keep their colors.
        _state.update { it.copy(pods = if (returning && name in it.pods) it.pods else it.pods + name, allPods = (it.allPods + name).sorted()) }
        markers += LogMarker.line(name, LogMarker.Joined, at)
        tail.add(name)
      } else {
        _state.update { it.copy(allPods = (it.allPods + name).sorted()) }
      }
    }
    if (markers.isNotEmpty()) deliver(markers)
  }

  /** The screen is back: the streams open again from their last line shown, still followed if they were. */
  fun foreground() {
    foreground = true
    tail.reopen(all = true)
  }

  /** The lines of the pods, container and run picked, read again; [asked] as for [loadHistory]. */
  private fun reload(asked: Boolean = false) {
    tail.clear()
    arrivals.clear()
    watchJob?.cancel()
    // A load still on its way reads another container or run: its lines must not land after this one's.
    loadJob?.cancel()
    val d = data ?: return
    // A pod deleted while followed keeps its chip and color until the log is read again.
    _state.update { it.copy(pods = readAgain(it.pods, deleted, order, PodLogs.MAX_FOLLOWED), loading = true, error = null) }
    val s = _state.value
    loadJob = viewModelScope.launch(waitFor(asked)) {
      try {
        val tailLines = if (s.pods.size > 1) (TAIL / s.pods.size).coerceAtLeast(100) else TAIL
        val results =
          coroutineScope {
            s.pods.map { pod ->
              async {
                runCatching {
                  val text = readRunLog(s.previous) { d.call(Priority.USER) { c -> c.logs(key.namespace, pod, s.container, s.previous, tailLines) } }
                  withContext(Dispatchers.Default) { text.lineSequence().filter { l -> l.isNotEmpty() }.map { l -> LogLine.parse(l, pod.takeIf { tagged }) }.toList() }
                }
              }
            }.awaitAll()
          }
        // A pod without a previous run (or not started yet) is skipped while others have lines.
        val ok = results.mapNotNull { it.getOrNull() }
        if (ok.isEmpty()) throw results.firstOrNull()?.exceptionOrNull() ?: TxtException(txt(R.string.logs_unavailable))
        val merged = withContext(Dispatchers.Default) { LogLine.merge(ok).takeLast(MAX_LINES) }
        // A pod whose log was read follows on from its container's start until it has a line; one not
        // started yet from its own start, before any run of its container, as an attempt can come
        // after the container started and before a read of the pods says so.
        starts.clear()
        waiting.clear()
        s.pods.zip(results).forEach { (pod, result) ->
          val read = lastRead[pod]
          val status = read?.let { statusOf(it, s.container) }
          val start = startOf(status)
          if (result.isSuccess && start != null) {
            starts[pod] = start
          } else if (status?.state?.running == null) {
            waiting += pod
            read?.let(::readFrom)?.let { starts[pod] = it }
          }
        }
        _state.update { it.copy(lines = merged, held = emptyList(), loading = false) }
        // A previous run has nothing more to come; the current one streams, paused or not.
        if (!s.previous) {
          tail.start(s.pods)
          watchPods()
        }
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.update { it.copy(lines = emptyList(), loading = false, error = app.failure(e)) }
      }
    }
  }

  /** The lines of [pod] on screen or waiting, which its stream follows on from when it first opens. */
  private fun shownOf(pod: String): List<LogLine> {
    val s = _state.value
    val source = pod.takeIf { tagged }
    return (s.lines + s.held).filter { it.source == source && it.marker == null }
  }

  /** The live stream of [pod] from [since] (from now without), its lines parsed off the main thread; [answered] when the server took it. */
  private fun openStream(pod: String, since: Instant?, answered: () -> Unit): Flow<LogLine> {
    val s = _state.value
    return flow {
      // A followed stream holds its connection open, so it does not take a turn in the queue.
      val c = (data ?: refuse(txt(R.string.error_no_cluster))).kube()
      // From its last line shown, else its start; from now without either.
      emitAll(c.followLogs(key.namespace, pod, s.container, tailLines = 0, since = since, answered = answered).map { raw -> LogLine.parse(raw, pod.takeIf { tagged }) })
    }.flowOn(Dispatchers.Default)
  }

  /** Whether [pod]'s stream ended for good: the pod is gone, or the container read stopped. */
  private suspend fun podEnd(pod: String): TailEnd? {
    val d = data ?: return null
    val found =
      try {
        d.call(Priority.VISIBLE) { it.getPod(key.namespace, pod) }
      } catch (e: KubeApiException) {
        if (e.code == 404) return TailEnd.Deleted
        throw e
      }
    if (found.metadata.deletionTimestamp != null) return TailEnd.Deleted
    val name = _state.value.container
    val status = statusOf(found, name) ?: return null
    if (status.state.running != null) return null
    val stopped = status.state.terminated ?: status.lastState.terminated ?: return null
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

  private fun instant(text: String): Instant? = runCatching { Instant.parse(text) }.getOrNull()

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

    const val TAIL = 500
    const val MAX_LINES = 2_000

    private const val SECOND_END = 999L

    /** How often the pods of a live log are read again, for the ones that join, leave or restart. */
    const val WATCH_MS = 5_000L

    /** How long the read that tells whether a pod's stream ended may take before it is opened again anyway. */
    const val END_CHECK_MS = 5_000L

    /** How many lines a history holds on screen: ten pages. */
    const val HISTORY_LINES = 5_000
  }
}
