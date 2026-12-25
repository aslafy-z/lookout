package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.ui.logs.Arrival
import casa.nerds.lookout.ui.logs.Arrivals
import casa.nerds.lookout.ui.logs.OpeningReplay
import android.os.SystemClock
import kotlinx.coroutines.flow.drop
import casa.nerds.lookout.ui.logs.TailEnd
import casa.nerds.lookout.ui.logs.RECONNECTED_MS
import casa.nerds.lookout.ui.logs.tailStatus
import casa.nerds.lookout.ui.logs.TailRow
import casa.nerds.lookout.ui.logs.Reconnected
import casa.nerds.lookout.ui.logs.TailState
import casa.nerds.lookout.ui.logs.LiveTail
import casa.nerds.lookout.ui.logs.LogOpening
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay
import java.time.Instant
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.LifecycleStartEffect
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.refuse
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.TalosLogKey
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.clusterFixes
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.ui.logs.LogLine
import casa.nerds.lookout.ui.logs.DockTitle
import casa.nerds.lookout.ui.logs.LogPane
import casa.nerds.lookout.ui.logs.LogOlder
import casa.nerds.lookout.ui.logs.Older
import casa.nerds.lookout.ui.logs.OlderSource
import casa.nerds.lookout.ui.logs.ReadBack
import casa.nerds.lookout.ui.logs.SourceRead
import casa.nerds.lookout.ui.logs.readBack
import casa.nerds.lookout.ui.logs.kept
import casa.nerds.lookout.data.ReadFailure
import androidx.compose.ui.res.pluralStringResource
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A Talos log as shown: its [lines], the [held] ones that came while paused, and what is past its
 * oldest line ([older]: [Older.START] once the machine gives nothing older, [failure] when a read
 * back failed).
 */
data class TalosLogState(
  val lines: List<LogLine> = emptyList(),
  val held: List<LogLine> = emptyList(),
  val loading: Boolean = true,
  val follow: Boolean = true,
  val filter: String = "",
  val older: Older = Older.MORE,
  val failure: ReadFailure? = null,
  /** Lines that waited and were dropped past [held]'s cap: a read back asks for them too, to find the lines shown. */
  val dropped: Int = 0,
)

/** Followed again: the lines that waited show after the others, at most [max], the newest; a read back past it goes. */
internal fun TalosLogState.followed(max: Int): TalosLogState {
  val all = lines + held
  return copy(follow = true, lines = all.takeLast(max), held = emptyList(), older = older.kept(all.size > max || held.any { it.marker?.hole == true }), failure = null, dropped = 0)
}

/** A batch of new lines: in place while followed, else waiting. */
internal fun TalosLogState.received(batch: List<LogLine>, max: Int): TalosLogState {
  if (!follow) return copy(held = (held + batch).takeLast(max), loading = false, dropped = dropped + maxOf(0, held.size + batch.size - max))
  val all = lines + batch
  return copy(lines = all.takeLast(max), loading = false, older = if (all.size > max || batch.any { it.marker?.hole == true }) older.kept(cut = true) else older)
}

/**
 * A Talos service's log, or the kernel's, read through the Talos API: a stream of its new lines,
 * and at once a read of its recent ones (the whole kernel buffer, the service's last
 * [LogOpening.TAIL]) drawn when it ends ([LiveTail]). The stream is kept open by itself: one that
 * breaks is opened again with a new read, and what was already shown is left out. Paused, the
 * lines that come wait.
 */
class TalosLogViewModel(private val app: LookoutApplication, private val key: TalosLogKey) : ViewModel() {
  private val _state = MutableStateFlow(TalosLogState())
  val state: StateFlow<TalosLogState> = _state.asStateFlow()
  private val parse: (String) -> LogLine = if (key.service == null) { line -> LogLine.parseDmesg(line) } else LogLine::parseService

  private val tail =
    LiveTail(
      viewModelScope,
      open = { _, _, _ -> fresh() },
      replay = { recent() },
      // A stream that closes by itself (an empty demo log) is over; one that breaks is opened again.
      ended = { _, broke -> if (broke == null) TailEnd.Closed else null },
      describe = app::failure,
      shown = { _state.value.let { it.lines + it.held } },
      deliver = ::deliver,
      // A service line's time is written in it; the kernel's is worked out again at each read.
      drifting = key.service == null,
    )
  val tailStates: StateFlow<Map<String, TailState>> = tail.states
  val reconnected: StateFlow<Reconnected?> = tail.reconnected
  val lastLineAt: StateFlow<Instant?> = tail.lastLineAt
  val settled: StateFlow<Boolean> = tail.settled
  private val arrivals = Arrivals()
  private val replay = OpeningReplay()
  val arrival: StateFlow<Arrival?> = arrivals.current
  private var foreground = true

  /** Where the machine is now. */
  @Volatile private var node = key.node

  /** Whether the log's first lines are shown: the reads after them (a reconnect's) say nothing of the start of the log. */
  @Volatile private var opened = false

  /** Whether the last read of the recent lines held all the machine keeps: the kernel's buffer, or fewer lines of a service than asked. */
  @Volatile private var readWhole = false

  /** A read back on its way, and how many lines it asked for: a retry asks for them again. */
  private var olderJob: Job? = null
  private var olderWant = ReadBack.PAGE

  /** The log read back: a service's newest lines, as many as asked; the kernel's whole buffer, whatever is asked. */
  private val older =
    OlderSource(SOURCE, mine = { it.marker == null }, drifting = key.service == null, whole = key.service == null, marks = { it.marker!!.hole }) { count ->
      val c = (app.currentData() ?: refuse(txt(R.string.error_no_cluster))).talos()
      withContext(Dispatchers.Default) {
        if (key.service == null) SourceRead(c.dmesg(node).map(parse)) else c.serviceTail(node, key.service, count).let { SourceRead(it.lines.map(parse), it.sent) }
      }
    }

  init {
    tail.start(listOf(SOURCE))
    // Another network (or none, or one again): the streams open again on it; one left on the old network may hang without failing.
    viewModelScope.launch { app.defaultNetwork.drop(1).collect { if (foreground) tail.reopen(all = true, force = true) } }
    // A stream opening again replays first: its first batch is no arrival.
    viewModelScope.launch { tail.states.collect { states -> if (states.values.any { it is TailState.Reconnecting }) replay.reopened() } }
  }

  fun setFilter(text: String) = _state.update { it.copy(filter = text) }

  /** Pauses the log, or follows it again: the lines that came show, and a broken stream opens first. */
  fun toggleFollow() {
    if (_state.value.follow) {
      _state.update { it.copy(follow = false) }
      return
    }
    // Following again keeps the newest lines: a read back on its way, or asked for, is left.
    olderJob?.cancel()
    _state.update { it.followed(MAX_LINES) }
    tail.reopen(all = false)
  }

  /** [ReadBack.PAGE] lines before the oldest one shown, as the reader nears it, while the log is paused. */
  fun loadOlder() {
    val s = _state.value
    if (s.older == Older.MORE && !s.follow && s.lines.isNotEmpty()) readOlder(ReadBack.PAGE)
  }

  /** Asks again for the older lines that could not be read. */
  fun retryOlder() {
    if (_state.value.older == Older.FAILED) readOlder(olderWant)
  }

  /** Toward the oldest line: the log pauses, and is read back to the start of what the machine gives, or until it holds [ReadBack.MAX_LINES]. */
  fun toOldest(): Boolean {
    _state.update { if (it.follow) it.copy(follow = false) else it }
    val s = _state.value
    if (s.lines.isEmpty() || s.older == Older.START || s.older == Older.CAP) return false
    readOlder(ReadBack.MAX_LINES)
    return true
  }

  /** Reads [want] lines before the oldest one shown ([readBack]) while the log is paused; following again leaves what it read. */
  private fun readOlder(want: Int) {
    val s = _state.value
    olderJob?.cancel()
    olderWant = want
    _state.update { it.copy(older = Older.LOADING, failure = null) }
    olderJob =
      viewModelScope.launch {
        try {
          val read = withContext(Dispatchers.Default) { readBack(s.lines, s.held, listOf(older), if (s.older == Older.START) setOf(SOURCE) else emptySet(), want, gap = s.dropped) }
          _state.update { now -> if (now.lines !== s.lines || now.follow) now.copy(older = now.older.kept(cut = false)) else now.copy(lines = read.lines, older = read.older) }
        } catch (e: kotlinx.coroutines.CancellationException) {
          throw e
        } catch (e: Exception) {
          _state.update { if (it.lines !== s.lines || it.follow) it.copy(older = it.older.kept(cut = false)) else it.copy(older = Older.FAILED, failure = app.failure(e)) }
        }
      }
  }

  /** The machine is at [address]: a log read at another one opens again there. */
  fun at(address: String?) {
    if (address == node) return
    node = address
    if (foreground) tail.reopen(all = true, force = true)
  }

  fun reconnect() = tail.reopen(all = false)

  fun background() {
    foreground = false
    tail.stop()
  }

  fun foreground() {
    foreground = true
    tail.reopen(all = true)
  }

  /**
   * The new lines, parsed off the main thread. A service's stream starts with its last
   * [LogOpening.OVERLAP] lines, which the read holds too, whichever of the two the machine serves
   * first: no line written between them is lost. The kernel's can only start at its end.
   */
  private fun fresh(): Flow<LogLine> =
    flow {
        val c = (app.currentData() ?: refuse(txt(R.string.error_no_cluster))).talos()
        emitAll(if (key.service == null) c.followDmesg(node, replay = false) else c.followServiceLogs(node, key.service, tail = LogOpening.OVERLAP))
      }
      .map(parse)
      .flowOn(Dispatchers.Default)

  /** The recent lines, read whole and parsed in one pass off the main thread. */
  private suspend fun recent(): List<LogLine> {
    val c = (app.currentData() ?: refuse(txt(R.string.error_no_cluster))).talos()
    return withContext(Dispatchers.Default) {
      val raw = if (key.service == null) c.dmesg(node) else c.serviceTail(node, key.service, LogOpening.TAIL).also { readWhole = it.sent < LogOpening.TAIL }.lines
      if (key.service == null) readWhole = true
      raw.map(parse)
    }
  }

  private suspend fun deliver(batch: List<LogLine>): Unit =
    withContext(Dispatchers.Default) {
      // The first lines shown start the log where the read they came from held all the machine keeps.
      val first = !opened
      _state.update { s -> (if (first && s.lines.isEmpty() && s.held.isEmpty()) s.copy(older = if (readWhole) Older.START else Older.MORE) else s).received(batch, MAX_LINES) }
      opened = true
      // The read a stream opens with is the recent lines, not lines arriving.
      val arrived = replay.over()
      arrivals.take(batch, SystemClock.uptimeMillis(), _state.value.follow && arrived)
    }

  private companion object {
    const val SOURCE = "talos"
    const val MAX_LINES = LogOpening.MAX_LINES
  }
}

@Composable
fun TalosLogScreen(key: TalosLogKey, onBack: () -> Unit, navigate: ((NavKey) -> Unit)? = null) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val vm: TalosLogViewModel = viewModel(key = key.toString()) { TalosLogViewModel(app, key) }
  val state by vm.state.collectAsStateWithLifecycle()
  val tailStates by vm.tailStates.collectAsStateWithLifecycle()
  val reconnected by vm.reconnected.collectAsStateWithLifecycle()
  val lastLineAt by vm.lastLineAt.collectAsStateWithLifecycle()
  val address = rememberMachineAddress(key.machine, key.node)
  LaunchedEffect(vm, address) { vm.at(address) }
  LifecycleStartEffect(vm) {
    vm.foreground()
    onStopOrDispose { vm.background() }
  }
  val now by produceState(Instant.now(), reconnected) {
    value = Instant.now()
    if (reconnected != null) {
      delay(RECONNECTED_MS)
      value = Instant.now()
    }
  }
  val tailStatus = tailStatus(tailStates, paused = !state.follow, lastLineAt = lastLineAt, reconnected = reconnected, now = now, lines = state.lines.isNotEmpty())
  // A stream open with nothing to say, over, or failed ends the wait: the empty log and its last row say the rest.
  val settled by vm.settled.collectAsStateWithLifecycle()
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val title = key.service ?: stringResource(R.string.machine_dmesg_title)
    // In the dock the title shares the row of the dock's controls.
    val docked = LocalDock.current?.expanded == false
    if (!docked) ScreenHeader(title, key.machine, onBack)
    val tailFixes = clusterFixes(navigate, vm::reconnect)
    LogPane(
      lines = state.lines,
      filter = state.filter,
      onFilter = vm::setFilter,
      loading = state.loading && !settled,
      error = null,
      follow = state.follow,
      onFollow = vm::toggleFollow,
      onPause = vm::toggleFollow,
      held = state.held.size,
      // Read back a page at a time as the reader nears the oldest line, only while paused: followed, the log keeps its newest lines.
      older =
        LogOlder(
          loading = state.older == Older.LOADING,
          note =
            when (state.older) {
              Older.START -> stringResource(if (key.service == null) R.string.logs_top_kernel else R.string.logs_top_machine)
              Older.CAP -> pluralStringResource(R.plurals.logs_history_cap, state.lines.size, state.lines.size)
              else -> null
            },
          more = if ((state.older == Older.MORE || state.older == Older.LOADING) && !state.follow) vm::loadOlder else null,
          failed = state.failure.takeIf { state.older == Older.FAILED && state.lines.isNotEmpty() },
          retry = vm::retryOlder,
          toStart = vm::toOldest,
        ),
      arrival = vm.arrival,
      tail = tailStatus?.let { status -> { TailRow(status, onResume = vm::toggleFollow, fixes = tailFixes, talos = true) } },
      modifier = Modifier.weight(1f),
      // Kernel messages have no service: the file says what they are, as talosctl names them.
      exportName = listOf(key.machine, key.service ?: "dmesg"),
      reading = stringResource(R.string.logs_connecting, key.machine),
      head = if (docked) { { DockTitle(title, key.machine) } } else null,
    )
  }
}
