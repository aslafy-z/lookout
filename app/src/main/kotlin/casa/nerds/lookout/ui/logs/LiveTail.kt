package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.data.PageReads
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Wait
import casa.nerds.lookout.data.batched
import casa.nerds.lookout.kube.StreamIdleException
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Why a source of a live log sends no more. */
sealed interface TailEnd {
  /** Its container stopped, with [code] at [at] as far as its pod says. */
  data class Exited(val code: Int?, val at: Instant?) : TailEnd

  /** Its pod is gone. */
  data object Deleted : TailEnd

  /** Its stream closed by itself, and the source has no other end to tell (an empty Talos log). */
  data object Closed : TailEnd
}

/** How one source of a live log stands. */
sealed interface TailState {
  /** Its stream is open, or opening for the first time. */
  data object Live : TailState

  /** Its stream broke at [since] and is being opened again ([attempt] so far). */
  data class Reconnecting(val since: Instant, val attempt: Int) : TailState

  /** It sends no more, for [end]. */
  data class Ended(val end: TailEnd) : TailState

  /** It could not be opened again since [since]; [failure] is the last answer. */
  data class Failed(val since: Instant, val failure: ReadFailure) : TailState
}

/** A reconnect that came through at [at], with the [away] lines written while the stream was down. */
data class Reconnected(val at: Instant, val away: Int)

/**
 * Drops what a stream opened again sends a second time, by one of two rules. With [timed] (a pod's
 * log, read again from the second of its last line: the kubelet stamps each line once), a line
 * older than the last one shown goes, one of the same time goes when it was shown, and a line
 * without a time goes with the line before it, except after the last line shown, where it is kept,
 * as it may not have been shown (a pod's log has none). Without (a Talos log: a service replaying
 * its last lines, the kernel its whole buffer), the replay is held until it is over ([settle]), and
 * only what follows the last place where the last [ANCHOR] lines shown appear, in order, is kept: a
 * line found by its text and the time written in it, or with [drifting] (the kernel, whose times
 * are worked out again from the uptime at each read, up to a second apart) by its text and a time
 * within [DRIFT] of its own, else, when no copy is found so (the node's clock stepped while away),
 * by its text alone. A replay where they do not appear is kept whole, and [matched] says so, for a
 * marker before it.
 */
class Resume(shown: List<LogLine>, timed: Boolean, private val drifting: Boolean = false) {
  private val last = if (timed) shown.lastOrNull { it.instant != null } else null
  private val at = last?.instant
  private val sameTime: Set<LogLine> = if (at == null) emptySet() else shown.filterTo(HashSet()) { it.instant == at }
  private val anchor = if (timed) emptyList() else shown.takeLast(ANCHOR)
  private val held = ArrayList<LogLine>()

  /** The last lines received, as many as [anchor]: matched there, not in [held], a copy overlapping the one before is found too. */
  private val recent = ArrayDeque<LogLine>()
  private var through = if (timed) at == null else anchor.isEmpty()

  /** Without times: whether lines are held until the replay is over. */
  val holding: Boolean
    get() = anchor.isNotEmpty() && !through

  /** Without times: whether the last lines shown appeared in the replay; only the lines after their last copy are held. */
  var matched = false
    private set

  /** With [drifting]: whether a copy of the last lines shown was found near their own times; one found by its text alone then counts no more. */
  private var nearMatched = false

  /** With times: whether the line before was dropped, which a line without a time follows. The one before the first is older than it. */
  private var dropping = true

  /** The lines of [line] to show: none while it may still be a line shown before. */
  fun take(line: LogLine): List<LogLine> {
    if (through) return listOf(line)
    if (at != null) {
      val time = line.instant ?: return if (dropping) emptyList() else listOf(line)
      val drop = time.isBefore(at) || time == at && line in sameTime
      // What follows the last line shown was not shown.
      dropping = drop && line != last
      return if (drop) emptyList() else listOf(line)
    }
    held += line
    recent.addLast(line)
    if (recent.size > anchor.size) recent.removeFirst()
    if (recent.size == anchor.size && anchor.indices.all { same(recent[it], anchor[it]) }) {
      val close = !drifting || anchor.indices.all { near(recent[it], anchor[it]) }
      if (close || !nearMatched) held.clear()
      nearMatched = nearMatched || close
      matched = true
    }
    return emptyList()
  }

  /** What is held once the replay is over: the lines after the last copy of the last lines shown, else all of it. */
  fun settle(): List<LogLine> {
    through = true
    return held.toList().also { held.clear() }
  }

  /** The same line as the source wrote it: its text, and its time as written ([LogLine.stamp]), else its instant, else its clock. */
  private fun same(a: LogLine, b: LogLine) = a.text == b.text && (drifting || (a.stamp ?: a.instant ?: a.time) == (b.stamp ?: b.instant ?: b.time))

  /** Whether a kernel line read again is the one shown: its time moved by [DRIFT] at most. */
  private fun near(a: LogLine, b: LogLine): Boolean {
    val x = a.instant
    val y = b.instant
    return if (x == null || y == null) x == y else Duration.between(x, y).abs() <= DRIFT
  }

  companion object {
    /** How many last lines shown are looked for in a replay. */
    const val ANCHOR = 3

    /** How far a kernel line's time moves between two reads, at most. */
    val DRIFT: Duration = Duration.ofSeconds(1)
  }
}

/** How long to wait before the [attempt]th opening of a broken stream: 1 s, then twice as long each time. */
fun backoffMs(attempt: Int): Long = 1_000L shl (attempt - 1).coerceIn(0, 5)

/**
 * The live streams of a log, one per source (a pod of a workload, a Talos service), each kept
 * open by itself, healthy once its server answers ([open]'s `answered`, a first line, or with
 * [silenceAnswers] a while without failing, for a stream that cannot tell): a stream that
 * ends or breaks ([ended] is told how) is asked whether its source is over,
 * else opened again after [backoffMs] up to [ATTEMPTS] times, from the last line shown of its
 * source ([Resume]: the lines it sent, which [shown] gives at first), so nothing is lost or
 * shown twice. Lines of every source reach
 * [deliver] a batch at a time. [stop] closes the streams and keeps how they stood (the screen
 * went to the background); [reopen] opens again the ones that are not over. While a stream is
 * down, the page that runs this waits for it ([PageReads], an overdue read). Sources come and go
 * ([add], [remove]) as pods do; [onEnd] hears of each that is over. A source with no line yet
 * opens from [startOf] (its container's start), so it misses none of its first lines. Without
 * [timed], a source replays its last lines at each opening: the replay is held until it stops
 * for [SETTLE_MS], at most [REPLAY_HOLD_MS] from its first line, and one that does not hold the
 * last lines shown comes after a [LogMarker.Replayed] line; [drifting] finds them by their text
 * and a time within a second, else by their text alone ([Resume]).
 */
class LiveTail(
  private val scope: CoroutineScope,
  private val open: (source: String, since: Instant?, answered: () -> Unit) -> Flow<LogLine>,
  private val ended: suspend (source: String, broke: Throwable?) -> TailEnd?,
  private val describe: (Throwable) -> ReadFailure,
  private val shown: (source: String) -> List<LogLine>,
  private val deliver: suspend (List<LogLine>) -> Unit,
  private val clock: () -> Instant = Instant::now,
  private val silenceAnswers: Boolean = false,
  private val onEnd: (source: String, end: TailEnd) -> Unit = { _, _ -> },
  private val startOf: (source: String) -> Instant? = { null },
  private val timed: Boolean = true,
  private val drifting: Boolean = false,
) {
  private val _states = MutableStateFlow<Map<String, TailState>>(emptyMap())
  val states: StateFlow<Map<String, TailState>> = _states.asStateFlow()

  private val _reconnected = MutableStateFlow<Reconnected?>(null)

  /** The last reconnect that came through, for the line that says so a moment. */
  val reconnected: StateFlow<Reconnected?> = _reconnected.asStateFlow()

  private val _settled = MutableStateFlow(false)

  /** Whether the first opening is over for one source at least: healthy, over or failed. A log waits for lines until then. */
  val settled: StateFlow<Boolean> = _settled.asStateFlow()

  private val _lastLineAt = MutableStateFlow<Instant?>(null)

  /** When the last line of any source came in. */
  val lastLineAt: StateFlow<Instant?> = _lastLineAt.asStateFlow()

  private val jobs = HashMap<String, Job>()

  /** The lines of the log shown, batched by [batches]; each [start] has its own, so no line of a log cleared reaches the next. */
  private var incoming = Channel<LogLine>(Channel.UNLIMITED)
  private var batches: Job? = null
  private var stoppedAt: Instant? = null

  /** Between [stop] and a [reopen] of all: the screen is away, and no stream opens. */
  private var stopped = false

  /** The sources [start] or [add] gave while [stopped], opened for the first time by [reopen]. */
  private val unopened = HashSet<String>()

  /**
   * The last lines each source sent, as many as [Resume] looks at: a stream opened again follows
   * on from them, not from the screen, which lacks the ones still in the batch.
   */
  private val sent = HashMap<String, ArrayDeque<LogLine>>()

  /**
   * The time of the last line of each source that had one, which its stream opened again starts
   * from: kept here, since a quiet source's lines can leave the lines the screen keeps.
   */
  private val sentAt = HashMap<String, Instant>()

  /** Lines written while away, summed over the sources reopened since the last reconnect came through. */
  private var away = 0

  /** Whether a source reopened since the last reconnect came through: one that ends or fails meanwhile is no reconnect. */
  private var back = false

  /** Opens a stream for each of [sources], following on from the lines shown. */
  fun start(sources: List<String>) {
    clear()
    _states.value = sources.associateWith { TailState.Live }
    val lines = Channel<LogLine>(Channel.UNLIMITED).also { incoming = it }
    batches = scope.launch { lines.receiveAsFlow().batched(BATCH_MS).collect { batch -> _lastLineAt.value = clock(); deliver(batch) } }
    sources.forEach(::first)
  }

  /** Opens a stream for [source] too, which joined the log (a new pod of the workload). */
  fun add(source: String) {
    if (source in _states.value) return
    _states.update { it + (source to TailState.Live) }
    first(source)
  }

  /** Opens [source]'s stream for the first time, or once the screen is back. */
  private fun first(source: String) {
    if (stopped) unopened += source else follow(source, reconnect = false)
  }

  /** Opens the stream of [source] again, though it failed or was over: its container runs now. It follows on from its last line. */
  fun revive(source: String) {
    if (source !in _states.value) return
    synchronized(jobs) { jobs.remove(source)?.cancel() }
    set(source, TailState.Live)
    first(source)
  }

  /** Closes the stream of [source] and forgets it: it left the log, and a marker says so. */
  fun remove(source: String) {
    synchronized(jobs) { jobs.remove(source)?.cancel() }
    sent.remove(source)
    sentAt.remove(source)
    unopened.remove(source)
    _states.update { it - source }
  }

  /** Closes every stream and forgets them, with the lines still on their way: another log is shown. */
  fun clear() {
    cancel()
    batches?.cancel()
    batches = null
    incoming.close()
    sent.clear()
    sentAt.clear()
    unopened.clear()
    stoppedAt = null
    away = 0
    back = false
    _states.value = emptyMap()
    _reconnected.value = null
    _settled.value = false
  }

  /** Closes every stream and keeps how each stood, to [reopen] them later; none opens meanwhile. */
  fun stop() {
    cancel()
    stopped = true
    if (stoppedAt == null && _states.value.isNotEmpty()) stoppedAt = clock()
  }

  private fun cancel() =
    synchronized(jobs) {
      jobs.values.forEach { it.cancel() }
      jobs.clear()
    }

  /**
   * Opens again the streams that are not over: with [all], every one that is not open now (the
   * screen came back); else only the broken ones, at once and with their attempts anew (a person
   * asked). With [force], open ones too: the network changed, and a stream on the old one may hang
   * without ever failing. After [stop], only [all] opens any: the screen is back.
   */
  fun reopen(all: Boolean, force: Boolean = false) {
    if (stopped && !all) return
    stopped = false
    val since = stoppedAt
    stoppedAt = null
    unopened.toList().also { unopened.clear() }.forEach { if (it in _states.value) follow(it, reconnect = false) }
    _states.value.forEach { (source, state) ->
      val running = synchronized(jobs) { jobs[source]?.isActive == true }
      val broken = state is TailState.Reconnecting || state is TailState.Failed
      if (state is TailState.Ended || !(broken || force || (all && !running))) return@forEach
      synchronized(jobs) { jobs.remove(source)?.cancel() }
      val down =
        when (state) {
          is TailState.Reconnecting -> state.since
          is TailState.Failed -> state.since
          else -> since ?: clock()
        }
      set(source, TailState.Reconnecting(down, 0))
      follow(source, reconnect = true)
    }
  }

  private fun set(source: String, state: TailState) = _states.update { if (source in it) it + (source to state) else it }

  private fun follow(source: String, reconnect: Boolean) {
    val job =
      scope.launch {
        val incoming = incoming
        var reopening = reconnect
        var attempt = 0
        while (true) {
          val resume = Resume(sentBy(source), timed, drifting)
          val since = sentAt[source] ?: startOf(source)
          var broke: Exception? = null
          var healthy = false
          var lastLine = clock()
          val reopened = reopening
          try {
            coroutineScope {
              var caughtUp = 0
              // The server answered (or a line came): a moment later the stream is healthy, and what came meanwhile is what it missed.
              val answered = CompletableDeferred<Unit>()
              // A stream that says nothing for a while ends the log's wait for lines; one whose source
              // cannot tell that it answered ([silenceAnswers]) counts as answered then.
              val quiet =
                launch {
                  delay(HEALTHY_MS)
                  _settled.value = true
                  if (silenceAnswers) answered.complete(Unit)
                }
              // Shows what the replay held: after a marker when it did not hold the last lines shown, as some may show twice.
              suspend fun release() {
                val replayed = !resume.matched
                val lines = resume.settle()
                if (lines.isEmpty()) return
                if (!healthy) caughtUp += lines.size else if (reopened) cameLate(lines.size)
                if (replayed) incoming.send(LogMarker.line(source, LogMarker.Replayed, clock()))
                lines.forEach { send(incoming, source, it) }
              }
              var hold: Job? = null
              var pause: Job? = null
              val settling =
                launch {
                  answered.await()
                  delay(SETTLE_MS)
                  // A replay coming in is part of what was missed.
                  hold?.join()
                  quiet.cancel()
                  healthy = true
                  _settled.value = true
                  attempt = 0
                  if (reopening) cameBack(source, caughtUp) else set(source, TailState.Live)
                  reopening = false
                }
              open(source, since) { answered.complete(Unit) }.collect { line ->
                answered.complete(Unit)
                lastLine = clock()
                // The replay is over once its lines stop coming for SETTLE_MS, or REPLAY_HOLD_MS after its first line, however busy the source.
                if (resume.holding) {
                  if (hold == null) hold = launch { delay(REPLAY_HOLD_MS); pause?.cancel(); release() }
                  pause?.cancel()
                  pause = launch { delay(SETTLE_MS); release(); hold?.cancel() }
                }
                for (shownLine in resume.take(line)) {
                  if (!healthy) caughtUp++
                  send(incoming, source, shownLine)
                }
              }
              settling.cancel()
              quiet.cancel()
              hold?.cancel()
              pause?.cancel()
              release()
            }
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            broke = e
          }
          // Quiet longer than a connection with no ping can be trusted: opened again at once, as it stood; a dead one fails there.
          if (broke is StreamIdleException && healthy) continue
          // Down is a state the last row tells: the log stops waiting for lines.
          _settled.value = true
          val end =
            try {
              ended(source, broke)
            } catch (e: CancellationException) {
              throw e
            } catch (_: Exception) {
              null
            }
          if (end != null) {
            _settled.value = true
            set(source, TailState.Ended(end))
            onEnd(source, end)
            settleReconnect()
            return@launch
          }
          // Closed without an error after a quiet while, its source not over: a proxy's idle timeout. Opened again at once, as it stood.
          if (broke == null && healthy && !clock().isBefore(lastLine.plusMillis(QUIET_CLOSE_MS))) continue
          attempt = if (healthy) 1 else attempt + 1
          val down = (_states.value[source] as? TailState.Reconnecting)?.since ?: clock()
          if (attempt > ATTEMPTS) {
            _settled.value = true
            set(source, TailState.Failed(down, describe(broke ?: IOException("The stream ended"))))
            settleReconnect()
            return@launch
          }
          set(source, TailState.Reconnecting(down, attempt))
          reopening = true
          val page = currentCoroutineContext()[PageReads]
          if (page != null) page.call(Wait.OVERDUE) { delay(backoffMs(attempt)) } else delay(backoffMs(attempt))
        }
      }
    synchronized(jobs) { jobs[source] = job }
  }

  /** The last lines [source] sent; at its first opening, the ones shown of it. */
  private fun sentBy(source: String): List<LogLine> =
    sent
      .getOrPut(source) {
        val shown = shown(source).filter { it.marker == null }
        shown.lastOrNull { it.instant != null }?.instant?.let { sentAt[source] = it }
        ArrayDeque(shown.takeLast(KEPT))
      }
      .toList()

  /** Sends [line] of [source] on to the batch, and keeps it as the last one [source] sent. */
  private suspend fun send(incoming: Channel<LogLine>, source: String, line: LogLine) {
    val last = sent.getOrPut(source) { ArrayDeque() }
    last.addLast(line)
    line.instant?.let { sentAt[source] = it }
    if (last.size > KEPT) last.removeFirst()
    incoming.send(line)
  }

  /** [source] is open again after [caughtUp] lines written while it was down. */
  private fun cameBack(source: String, caughtUp: Int) {
    synchronized(this) {
      away += caughtUp
      back = true
    }
    set(source, TailState.Live)
    settleReconnect()
  }

  /**
   * [lines] written while away came after their stream was taken as back: a replay slower than its
   * connect. The reconnect still to come counts them, else the last one says them anew.
   */
  private fun cameLate(lines: Int) {
    if (_states.value.values.any { it is TailState.Reconnecting }) synchronized(this) { away += lines }
    else _reconnected.update { it?.let { last -> Reconnected(clock(), last.away + lines) } }
  }

  /**
   * Once no stream is being opened again, the reconnect is over and says how many lines it brought,
   * if one came back and is live; with none live, it is over with nothing to say.
   */
  private fun settleReconnect() {
    val states = _states.value.values
    if (states.any { it is TailState.Reconnecting }) return
    if (states.none { it is TailState.Live }) {
      synchronized(this) {
        away = 0
        back = false
      }
      return
    }
    val (lines, came) =
      synchronized(this) {
        (away to back).also {
          away = 0
          back = false
        }
      }
    if (came) _reconnected.value = Reconnected(clock(), lines)
  }

  companion object {
    /** How many times a broken stream is opened again before it is told as failed: about half a minute. */
    const val ATTEMPTS = 5

    /** How long a first opening may answer nothing before the log stops waiting for lines. */
    const val HEALTHY_MS = 2_000L

    /** How long after its server answered a stream counts as healthy: the lines it missed come meanwhile. */
    const val SETTLE_MS = 1_000L

    const val BATCH_MS = 150L

    /** How long a healthy stream says nothing before a close without an error is taken as an idle timeout, not a break. */
    const val QUIET_CLOSE_MS = 10_000L

    /** How long a replay without times is held at most from its first line, matched or not, however busy its source. */
    const val REPLAY_HOLD_MS = 5_000L

    /** The most last lines kept of a source for [Resume], which reads the last ones of the last time: more lines of one same time are rare. */
    private const val KEPT = 1_000
  }
}
