package casa.nerds.lookout.ui.logs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.batched
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.kube.WorkloadRef
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
) {
  /** Worked out once, where the line is made: a list asks every line at each pass. */
  val isError: Boolean = severe || ERROR.containsMatchIn(text)

  /** The fields as one line, `key=value key=value`. */
  val fieldText: String = if (fields.isEmpty()) "" else fields.joinToString(" ") { (k, v) -> "$k=$v" }

  /** What a filter or a copy sees: the message and its fields. */
  val fullText: String
    get() = if (fields.isEmpty()) text else "$text $fieldText".trim()

  companion object {
    private val ERROR = Regex("""\b(error|fatal|panic|exception|traceback)\b""", RegexOption.IGNORE_CASE)

    private val CLOCK = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")

    /** [instant] on the phone's clock: logs carry UTC, the reader lives in their own time zone. */
    fun clock(instant: Instant): String = CLOCK.format(instant.atZone(java.time.ZoneId.systemDefault()))

    /** Talos runs on UTC: a wall-clock time from its logs, for today, on the phone's clock. */
    private fun utcClock(hms: String): String =
      runCatching { clock(java.time.LocalDate.now(java.time.ZoneOffset.UTC).atTime(java.time.LocalTime.parse(hms)).toInstant(java.time.ZoneOffset.UTC)) }.getOrDefault(hms)

    /** Splits the RFC 3339 timestamp the API adds with timestamps=true. */
    fun parse(raw: String, source: String? = null): LogLine {
      val space = raw.indexOf(' ')
      val head = if (space > 0) raw.substring(0, space) else ""
      if (head.length < 20 || head[4] != '-' || head[10] != 'T') return LogLine(null, raw, source = source)
      val instant = runCatching { Instant.parse(head) }.getOrNull()
      return LogLine(instant?.let(::clock) ?: head.substring(11, 19), raw.substring(space + 1), instant, source)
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
    private val GO_LOG = Regex("""^\d{4}/\d\d/\d\d (\d\d:\d\d:\d\d)(?:\.\d+)? (.*)$""")
    private val KLOG = Regex("""^([IWEF])\d{4} (\d\d:\d\d:\d\d)\.\d+\s+\d+ (.*)$""")
    private val JSON_TS = Regex(""""ts":"(\d{4}-\d\d-\d\dT[^"]+)"""")
    private val JSON_LEVEL = Regex(""""level":"(error|fatal|panic|dpanic)"""")

    /** A kernel message as Talos sends it: `kern:    err: [2026-12-04T10:00:05.1Z]: text`. */
    fun parseDmesg(raw: String): LogLine {
      val m = DMESG.find(raw) ?: return LogLine(null, raw)
      val (facility, level, stamp, hms, text) = m.destructured
      val time = runCatching { clock(Instant.parse(stamp)) }.getOrDefault(hms)
      return LogLine(time, "$facility.$level  $text", severe = level in SEVERE_KERNEL)
    }

    /** A Talos service log line, in whichever format the service writes: RFC 3339, Go log, klog or JSON. */
    fun parseService(raw: String): LogLine {
      parse(raw).takeIf { it.time != null }?.let { return it }
      GO_LOG.find(raw)?.let { return LogLine(utcClock(it.groupValues[1]), it.groupValues[2]) }
      KLOG.find(raw)?.let { return LogLine(utcClock(it.groupValues[2]), it.groupValues[3], severe = it.groupValues[1] == "E" || it.groupValues[1] == "F") }
      JSON_TS.find(raw)?.let { m ->
        val time = runCatching { clock(Instant.parse(m.groupValues[1])) }.getOrDefault(m.groupValues[1].substring(11, 19))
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
  val pods: List<String> = emptyList(),
  val onlyPod: String? = null,
  val containers: List<String> = emptyList(),
  /** Containers that restarted at least once, in any of the pods: only they have a previous run. */
  val restarted: Set<String> = emptySet(),
  val container: String? = null,
  val previous: Boolean = false,
  val follow: Boolean = false,
  val filter: String = "",
  val lines: List<LogLine> = emptyList(),
  val loading: Boolean = true,
  val error: String? = null,
) {
  /** The lines of the pod picked, before the text filter. */
  val fromPod: List<LogLine>
    get() = if (onlyPod == null) lines else lines.filter { it.source == onlyPod }
}

/**
 * Shows the last lines of one container, the current or the previous run, and can follow it.
 * For a workload, the same container of each of its pods, merged by time.
 */
class LogsViewModel(private val app: LookoutApplication, private val key: LogsKey) : ViewModel() {

  // The current run follows from the start; a previous run has nothing more to come.
  private val _state = MutableStateFlow(LogsUiState(container = key.container, previous = key.previous, follow = !key.previous))
  val state: StateFlow<LogsUiState> = _state.asStateFlow()
  private var followJob: Job? = null
  private var loadJob: Job? = null
  private var data: ClusterData? = null

  init {
    viewModelScope.launch {
      try {
        val d = app.currentData() ?: throw IllegalStateException("No cluster selected")
        data = d
        val pods =
          d.call(Priority.USER) { c ->
            if (key.kind == "Pod") listOf(c.getPod(key.namespace, key.name))
            else c.listPods(key.namespace).items.filter { it.workload == WorkloadRef(key.kind, key.namespace, key.name) && it.status.phase != "Succeeded" }
          }
        if (pods.isEmpty()) throw IllegalStateException(NO_PODS)
        val names = pods.first().spec.containers.map { it.name }
        val pick = key.container ?: pods.flatMap { it.status.containerStatuses }.maxByOrNull { it.restartCount }?.name ?: names.firstOrNull()
        val restarted = pods.flatMap { it.status.containerStatuses }.filter { it.restartCount > 0 || it.lastState.terminated != null }.map { it.name }.toSet()
        _state.update { it.copy(pods = pods.map { p -> p.metadata.name }.sorted(), containers = names, container = pick, restarted = restarted) }
        reload()
      } catch (e: Exception) {
        _state.update { it.copy(loading = false, error = e.message) }
      }
    }
  }

  fun pickContainer(name: String) {
    // A container that never restarted has no previous run: back to the current one.
    _state.update { it.copy(container = name, previous = it.previous && name in it.restarted, follow = if (it.previous && name !in it.restarted) true else it.follow) }
    reload()
  }

  fun setPrevious(previous: Boolean) {
    _state.update { it.copy(previous = previous, follow = if (previous) false else it.follow) }
    reload()
  }

  fun setFilter(text: String) = _state.update { it.copy(filter = text) }

  fun onlyPod(pod: String?) = _state.update { it.copy(onlyPod = pod) }

  fun toggleFollow() {
    val follow = !_state.value.follow
    _state.update { it.copy(follow = follow, previous = if (follow) false else it.previous) }
    if (follow) startFollow() else followJob?.cancel()
  }

  private fun reload() {
    followJob?.cancel()
    // A load still on its way reads another container or run: its lines must not land after this one's.
    loadJob?.cancel()
    val d = data ?: return
    val s = _state.value
    _state.update { it.copy(loading = true, error = null) }
    loadJob = viewModelScope.launch {
      try {
        val tail = if (s.pods.size > 1) (TAIL / s.pods.size).coerceAtLeast(100) else TAIL
        val tagged = s.pods.size > 1
        val results =
          coroutineScope {
            s.pods.map { pod ->
              async {
                runCatching {
                  val text = d.call(Priority.USER) { c -> c.logs(key.namespace, pod, s.container, s.previous, tail) }
                  if (text.startsWith("unable to retrieve container logs")) throw IllegalStateException(UNAVAILABLE)
                  withContext(Dispatchers.Default) { text.lineSequence().filter { l -> l.isNotEmpty() }.map { l -> LogLine.parse(l, pod.takeIf { tagged }) }.toList() }
                }
              }
            }.awaitAll()
          }
        // A pod without a previous run (or not started yet) is skipped while others have lines.
        val ok = results.mapNotNull { it.getOrNull() }
        if (ok.isEmpty()) throw results.first().exceptionOrNull() ?: IllegalStateException(UNAVAILABLE)
        val merged = withContext(Dispatchers.Default) { LogLine.merge(ok).takeLast(MAX_LINES) }
        _state.update { it.copy(lines = merged, loading = false) }
        if (_state.value.follow) startFollow()
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.update { it.copy(lines = emptyList(), loading = false, error = e.message) }
      }
    }
  }

  private fun startFollow() {
    followJob?.cancel()
    val d = data ?: return
    val s = _state.value
    followJob =
      viewModelScope.launch {
        // A followed stream holds its connection open, so it does not take a turn in the queue.
        val c = d.kube()
        try {
          val tagged = s.pods.size > 1
          // Resume each pod from its last line shown, so nothing written since the load is lost.
          val shown = _state.value.lines
          val seen = shown.takeLast(SEEN).toHashSet()
          s.pods
            .map { pod ->
              val since = shown.lastOrNull { it.source == pod.takeIf { tagged } && it.instant != null }?.instant
              c.followLogs(key.namespace, pod, s.container, tailLines = 0, since = since).map { raw -> LogLine.parse(raw, pod.takeIf { tagged }) }.filter { it !in seen }
            }
            .merge()
            // Lines are parsed and put in their place off the main thread.
            .flowOn(Dispatchers.Default)
            .batched(BATCH_MS)
            .collect { batch -> withContext(Dispatchers.Default) { _state.update { s -> s.copy(lines = batch.fold(s.lines) { acc, line -> LogLine.insert(acc, line) }.takeLast(MAX_LINES)) } } }
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          _state.update { it.copy(follow = false, error = e.message) }
        }
      }
  }

  private companion object {
    const val TAIL = 500
    const val BATCH_MS = 150L
    const val MAX_LINES = 2_000
    const val SEEN = 500
    const val UNAVAILABLE = "This run's log is no longer kept by the kubelet."
    const val NO_PODS = "No pod of this workload is running now."
  }
}
