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
import kotlinx.coroutines.CoroutineStart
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

/** Why the stream of a source stopped, when opening it again at once is of no use: it is over ([TailEnd]), or not started ([StartWait]). */
sealed interface TailStop

/** Why a source of a live log sends no more. */
sealed interface TailEnd : TailStop {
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

  /** Its container has not started: nothing is asked of it until [LiveTail.revive], once it runs. */
  data class Waiting(val wait: StartWait) : TailState

  /** It sends no more, for [end]. */
  data class Ended(val end: TailEnd) : TailState

  /** It could not be opened again since [since]; [failure] is the last answer. */
  data class Failed(val since: Instant, val failure: ReadFailure) : TailState
}

/** A reconnect that came through at [at], with the [away] lines written while the stream was down, 0 when some were skipped: their number is not known. */
data class Reconnected(val at: Instant, val away: Int)

/**
 * Drops what a stream opened again sends a second time, by one of two rules. With [timed] (a pod's
 * log, read again from the second of its last line: the kubelet stamps each line once), a line
 * older than the last one shown goes, one of the same time goes when it was shown, and a line
 * without a time goes with the line before it, except after the last line shown, where it is kept,
 * as it may not have been shown (a pod's log has none). Without (a Talos log: the read of a
 * service's last lines, of the kernel's whole buffer), the replay is held until it is over
 * ([settle], or [after] for a read whole), and only what follows the last place where the last
 * [ANCHOR] lines shown appear, in order, is kept: a line found by its text and the time written in
 * it, or with [drifting] (the kernel, whose times are worked out again from the uptime at each
 * read, up to a second apart) by its text and a time within [DRIFT] of its own ([sameLine]). A
 * replay where they do not appear (the buffer wrapped, or the node's clock stepped while away) is
 * kept whole, and [replayed] says so, for a marker before it. A replay with nothing shown before
 * ([opening]) is new whole.
 */
class Resume(shown: List<LogLine>, private val timed: Boolean, private val drifting: Boolean = false) {
  private val last = if (timed) shown.lastOrNull { it.instant != null } else null

  /** With times: the time of the last line shown, which the stream follows on from. */
  val at: Instant? = last?.instant
  private val sameTime: Set<LogLine> = if (at == null) emptySet() else shown.filterTo(HashSet()) { it.instant == at }
  private val anchor = if (timed) emptyList() else shown.takeLast(ANCHOR)
  private val held = ArrayList<LogLine>()

  /** The last lines received, as many as [anchor]: matched there, not in [held], a copy overlapping the one before is found too. */
  private val recent = ArrayDeque<LogLine>()
  private var through = timed && at == null

  /** Without times: nothing was shown of the source, so its whole replay is new and opens the log. */
  val opening: Boolean = !timed && anchor.isEmpty()

  /** Without times: whether the last lines shown appeared in the replay; only the lines after their last copy are held. */
  var matched = false
    private set

  /** Without times: whether lines were shown and the replay did not hold them, so some above may show again. */
  val replayed: Boolean
    get() = anchor.isNotEmpty() && !matched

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
    if (anchor.isEmpty()) return emptyList()
    recent.addLast(line)
    if (recent.size > anchor.size) recent.removeFirst()
    if (recent.size == anchor.size && anchor.indices.all { sameLine(recent[it], anchor[it], drifting) }) {
      held.clear()
      matched = true
    }
    return emptyList()
  }

  /** What is held once the replay is over: the lines after the last copy of the last lines shown, else all of it. */
  fun settle(): List<LogLine> {
    through = true
    return held.toList().also { held.clear() }
  }

  /** The lines of [replay], read whole, to show. */
  fun after(replay: List<LogLine>): List<LogLine> = replay.flatMap(::take) + settle()

  companion object {
    /** How many last lines shown are looked for in a replay. */
    const val ANCHOR = 3

    /** How far a kernel line's time moves between two reads, at most. */
    val DRIFT: Duration = Duration.ofSeconds(1)
  }
}

/** The same line as the source wrote it: its text, and its time as written ([LogLine.stamp]), else its instant, else its clock; with [drifting], a time [near] its own. */
internal fun sameLine(a: LogLine, b: LogLine, drifting: Boolean): Boolean =
  a.text == b.text && if (drifting) near(a, b) else (a.stamp ?: a.instant ?: a.time) == (b.stamp ?: b.instant ?: b.time)

/** Whether a kernel line read again is the same: its time moved by [Resume.DRIFT] at most. */
private fun near(a: LogLine, b: LogLine): Boolean {
  val x = a.instant
  val y = b.instant
  return if (x == null || y == null) x == y else Duration.between(x, y).abs() <= Resume.DRIFT
}

/**
 * Where the stream of a source's new lines meets the read of its lines before them. The read may
 * end with lines the stream sends too: those written while both opened, or the last lines a
 * service's stream starts with. The stream's first lines are held
 * while they are, in order, lines of the read; once they are its last ones they are dropped, and
 * at the first line that is not, the ones held that do not repeat its end are new. Lines are told
 * apart as [Resume] does ([sameLine]). [flush] ends the seam with what is held.
 */
class Seam(private val read: List<LogLine>, private val drifting: Boolean) {
  private val held = ArrayList<LogLine>()

  /** Where in [read] the lines held may start: each place they are found, in order. */
  private var starts: List<Int> = read.indices.toList()

  /** How many of the lines held repeat the end of [read], at their longest place. */
  private var repeated = 0
  private var through = read.isEmpty()

  /** The lines of [line] to show: none while it may be a line of the read. */
  fun take(line: LogLine): List<LogLine> {
    if (through) return listOf(line)
    val k = held.size
    val next = starts.filter { it + k < read.size && sameLine(read[it + k], line, drifting) }
    if (next.isEmpty()) return flush() + line
    held += line
    starts = next
    if (next.any { it + held.size == read.size }) repeated = held.size
    return if (next.all { it + held.size == read.size }) flush() else emptyList()
  }

  /** Whether lines are held: they may yet be the read's last ones. */
  val holding: Boolean
    get() = held.isNotEmpty()

  /** Ends the seam: the lines held that do not repeat the end of the read, which are new. */
  fun flush(): List<LogLine> {
    through = true
    return held.drop(repeated).also { held.clear() }
  }
}

/** Lines sent on together, never split across batches; a [whole] one ends its batch at once. */
private class Run(val lines: List<LogLine>, val whole: Boolean)

/** How long to wait before the [attempt]th opening of a broken stream: 1 s, then twice as long each time. */
fun backoffMs(attempt: Int): Long = 1_000L shl (attempt - 1).coerceIn(0, 5)

/**
 * The live streams of a log, one per source (a pod of a workload, a Talos service), each kept
 * open by itself, healthy once its server answers ([open]'s `answered`, or a first line): a
 * stream that ends or breaks ([ended] is told how) is asked whether its source is over, or not
 * started, which waits for [revive] however long it takes, else opened again after [backoffMs] up to [ATTEMPTS] times, from the last line shown of its
 * source ([Resume]: the lines it sent, which [shown] gives at first), so nothing is lost or
 * shown twice. Lines of every source reach
 * [deliver] a batch at a time. [stop] closes the streams and keeps how they stood (the screen
 * went to the background); [reopen] opens again the ones that are not over. While a stream is
 * down, the page that runs this waits for it ([PageReads], an overdue read). Sources come and go
 * ([add], [remove]) as pods do; [onEnd] hears of each that is over. A source with no line yet
 * opens from [startOf] (its container's start), so it misses none of its first lines.
 *
 * With [replay] (a Talos log, which cannot be read from a time), each opening asks for the source's
 * new lines ([open]) and, at once, reads its recent ones ([replay]: a service's last lines, the
 * kernel's whole buffer) in one call that ends: what the read holds after the last lines shown
 * ([Resume]; all of it when the log opens) and what the stream sent meanwhile, past the lines both
 * hold ([Seam]), reach [deliver] in one batch when the read ends, so the log does not scroll while
 * its recent lines come in. A read that does not hold the last lines shown comes after a
 * [LogMarker.Replayed] line; [drifting] finds them by their text and a time within a second.
 * Lines sent together reach [deliver] together.
 *
 * A stream that carries times is read again from the second of its last line shown, so that line
 * comes first. A first line later than it means the ones between were left out ([open] asks for a
 * share of them only) or are gone (the node rotated the file): a [LogMarker.Skipped] line says so
 * where they would be, unless the source [ranSince], whose restart has its own marker.
 */
class LiveTail(
  private val scope: CoroutineScope,
  private val open: (source: String, since: Instant?, answered: () -> Unit) -> Flow<LogLine>,
  private val ended: suspend (source: String, broke: Throwable?) -> TailStop?,
  private val describe: (Throwable) -> ReadFailure,
  private val shown: (source: String) -> List<LogLine>,
  private val deliver: suspend (List<LogLine>) -> Unit,
  private val clock: () -> Instant = Instant::now,
  private val onEnd: (source: String, end: TailEnd) -> Unit = { _, _ -> },
  private val startOf: (source: String) -> Instant? = { null },
  private val replay: (suspend (source: String) -> List<LogLine>)? = null,
  private val drifting: Boolean = false,
  private val ranSince: suspend (source: String, at: Instant) -> Boolean = { _, _ -> false },
) {
  /** Lines carry the time a stream is read again from: a pod's log, not a Talos log. */
  private val timed = replay == null

  private val _states = MutableStateFlow<Map<String, TailState>>(emptyMap())
  val states: StateFlow<Map<String, TailState>> = _states.asStateFlow()

  private val _reconnected = MutableStateFlow<Reconnected?>(null)

  /** The last reconnect that came through, for the line that says so a moment. */
  val reconnected: StateFlow<Reconnected?> = _reconnected.asStateFlow()

  private val _settled = MutableStateFlow(false)

  /** Whether the first opening is over for one source at least: healthy, over or failed. A log waits for lines until then. */
  val settled: StateFlow<Boolean> = _settled.asStateFlow()

  private val _lastLineAt = MutableStateFlow<Instant?>(null)

  /** When the last line of any source came in since [start]: null while the streams sent none. */
  val lastLineAt: StateFlow<Instant?> = _lastLineAt.asStateFlow()

  private val jobs = HashMap<String, Job>()

  /**
   * The lines of the log shown, batched by [batches], in the runs they were sent in: a replay held
   * is one run, never split across two batches. Each [start] has its own, so no line of a log
   * cleared reaches the next.
   */
  private var incoming = Channel<Run>(Channel.UNLIMITED)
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

  /** [sentAt] of each source when its stream last stopped ([stoppedAfter]). */
  private val lastBeforeStop = HashMap<String, Instant>()

  /** How many times the stream of each source stopped ([stops]). */
  private val stopCounts = HashMap<String, Int>()

  /** Lines written while away, summed over the sources reopened since the last reconnect came through. */
  private var away = 0

  /** Whether lines written while away were skipped, by a source reopened since then: [away] is not all of them. */
  private var skipped = false

  /** Whether a source reopened since the last reconnect came through: one that ends or fails meanwhile is no reconnect. */
  private var back = false

  /** Opens a stream for each of [sources], following on from the lines shown. */
  fun start(sources: List<String>) {
    clear()
    _states.value = sources.associateWith { TailState.Live }
    val lines = Channel<Run>(Channel.UNLIMITED).also { incoming = it }
    batches =
      scope.launch {
        // A read drawn whole is shown at once, not after a batch's wait.
        lines.receiveAsFlow().batched(BATCH_MS) { it.whole }.collect { runs ->
          _lastLineAt.value = clock()
          deliver(runs.flatMap { it.lines })
        }
      }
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

  /** What [source] waits for now, while its container has not started. */
  fun waits(source: String, wait: StartWait) = _states.update { if (it[source] is TailState.Waiting) it + (source to TailState.Waiting(wait)) else it }

  /** Opens the stream of [source] again, though it failed, was over or waited: its container runs now. It follows on from its last line. */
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
    lastBeforeStop.remove(source)
    stopCounts.remove(source)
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
    lastBeforeStop.clear()
    stopCounts.clear()
    unopened.clear()
    stoppedAt = null
    away = 0
    skipped = false
    back = false
    _states.value = emptyMap()
    _reconnected.value = null
    _settled.value = false
    _lastLineAt.value = null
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
   * Opens again the streams that are not over and whose container started: with [all], every one that is not open now (the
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
      if (state is TailState.Ended || state is TailState.Waiting || !(broken || force || (all && !running))) return@forEach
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
          try {
            coroutineScope {
              var caughtUp = 0
              // The first line that carries a time tells whether lines are missing before it.
              var first: Instant? = null
              var hole = false
              // A stream that says nothing for a while ends the log's wait for lines. A read on its way
              // is waited for longer: the skeleton stays until its lines are drawn.
              val quiet =
                launch {
                  delay(if (replay == null) HEALTHY_MS else READ_WAIT_MS)
                  _settled.value = true
                }
              // What came until now is what the stream missed: it is healthy from here.
              fun live() {
                quiet.cancel()
                healthy = true
                _settled.value = true
                attempt = 0
                // Opened again before any line was shown (the screen left during the first read): no reconnect to tell.
                if (reopening && !resume.opening) cameBack(source, caughtUp, hole) else {
                  set(source, TailState.Live)
                  settleReconnect()
                }
                reopening = false
              }
              val read = replay
              if (read == null) {
                // The server answered (or a line came): a moment later the stream is healthy.
                val answered = CompletableDeferred<Unit>()
                val settling =
                  launch {
                    answered.await()
                    delay(SETTLE_MS)
                    live()
                  }
                open(source, since) { answered.complete(Unit) }.collect { line ->
                  answered.complete(Unit)
                  lastLine = clock()
                  val at = line.instant
                  val shownTo = resume.at
                  if (first == null && at != null) {
                    first = at
                    if (shownTo != null && at > shownTo) {
                      hole = true
                      // Outlives this opening: the next one follows on from past the hole and would not see it.
                      scope.launch {
                        if (ranSince(source, shownTo)) hole = false
                        else incoming.trySend(Run(listOf(LogStream.of(source).let { LogMarker.line(it.pod, LogMarker.Skipped, at.minusNanos(1), it.container) }), whole = false))
                      }
                    }
                  }
                  val shown = resume.take(line)
                  if (shown.isNotEmpty()) {
                    if (!healthy) caughtUp += shown.size
                    send(incoming, source, shown)
                  }
                }
                settling.cancel()
              } else {
                // The new lines are asked for before the read, which then holds the lines written before
                // them, if the machine serves the two in that order.
                val fresh = Channel<LogLine>(Channel.UNLIMITED)
                launch(start = CoroutineStart.UNDISPATCHED) {
                  try {
                    open(source, since) {}.collect { fresh.send(it) }
                    fresh.close()
                  } catch (e: CancellationException) {
                    throw e
                  } catch (e: Exception) {
                    fresh.close(e)
                  }
                }
                val replayed = read(source)
                lastLine = clock()
                val lines = resume.after(replayed)
                // A read without the last lines shown: some above may show again.
                val marked = resume.replayed
                // Lines that open the log were never shown: none of them was written while away.
                if (!resume.opening) caughtUp += lines.size
                val seam = Seam(replayed, drifting)
                val run = ArrayList(lines)
                while (true) run += seam.take(fresh.tryReceive().getOrNull() ?: break)
                if (run.isNotEmpty()) send(incoming, source, run, before = if (marked && lines.isNotEmpty()) listOf(LogMarker.line(source, LogMarker.Replayed, clock())) else emptyList(), whole = true)
                // The read is drawn: the log stops waiting. The stream counts as healthy once it stayed open a moment.
                _settled.value = true
                val settling =
                  launch {
                    delay(SETTLE_MS)
                    live()
                  }
                // Lines the seam holds, the stream stopped a while partway through the read's end, are new.
                var ending: Job? = null
                fun hold() {
                  ending?.cancel()
                  ending = if (!seam.holding) null else launch { delay(SETTLE_MS); seam.flush().takeIf { it.isNotEmpty() }?.let { send(incoming, source, it) } }
                }
                hold()
                for (line in fresh) {
                  lastLine = clock()
                  val shown = seam.take(line)
                  if (shown.isNotEmpty()) send(incoming, source, shown)
                  hold()
                }
                settling.cancel()
                ending?.cancel()
                seam.flush().takeIf { it.isNotEmpty() }?.let { send(incoming, source, it) }
              }
              quiet.cancel()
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
          val stop =
            try {
              ended(source, broke)
            } catch (e: CancellationException) {
              throw e
            } catch (_: Exception) {
              null
            }
          if (stop != null) {
            stopped(source)
            when (stop) {
              is StartWait -> set(source, TailState.Waiting(stop))
              is TailEnd -> {
                set(source, TailState.Ended(stop))
                onEnd(source, stop)
              }
            }
            settleReconnect()
            return@launch
          }
          // Closed without an error after a quiet while, its source not over: a proxy's idle timeout. Opened again at once, as it stood.
          if (broke == null && healthy && !clock().isBefore(lastLine.plusMillis(QUIET_CLOSE_MS))) continue
          stopped(source)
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

  /**
   * The time of the last line [source] sent before its stream last stopped on its own (it ended,
   * broke, or closed other than after a quiet while), null before it ever did: where a container's run ended
   * when it stopped for a restart. A stream closed here ([stop], a forced reopen) does not count.
   */
  fun stoppedAfter(source: String): Instant? = lastBeforeStop[source]

  /** Whether [source] sent or showed a line its stream opened again follows on from. */
  fun followsOn(source: String): Boolean = source in sentAt

  /** How many times the stream of [source] stopped as [stoppedAfter] counts it: a reader tells whether it stopped since it last looked. */
  fun stops(source: String): Int = stopCounts[source] ?: 0

  /** The stream of [source] stopped on its own: its last line sent ends what it read ([stoppedAfter]). */
  private fun stopped(source: String) {
    sentAt[source]?.let { lastBeforeStop[source] = it }
    stopCounts[source] = (stopCounts[source] ?: 0) + 1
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

  /**
   * Sends [lines] of [source] on to the batch in one run, after the markers [before], and keeps
   * them as the last ones [source] sent. A [whole] run ends its batch at once.
   */
  private suspend fun send(incoming: Channel<Run>, source: String, lines: List<LogLine>, before: List<LogLine> = emptyList(), whole: Boolean = false) {
    val last = sent.getOrPut(source) { ArrayDeque() }
    for (line in lines) {
      last.addLast(line)
      line.instant?.let { sentAt[source] = it }
      if (last.size > KEPT) last.removeFirst()
    }
    incoming.send(Run(before + lines, whole))
  }

  /** [source] is open again after [caughtUp] lines written while it was down, and others skipped with [hole]. */
  private fun cameBack(source: String, caughtUp: Int, hole: Boolean) {
    synchronized(this) {
      away += caughtUp
      if (hole) skipped = true
      back = true
    }
    set(source, TailState.Live)
    settleReconnect()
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
        skipped = false
        back = false
      }
      return
    }
    val (lines, came) =
      synchronized(this) {
        ((if (skipped) 0 else away) to back).also {
          away = 0
          skipped = false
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

    /** How long a read of recent lines may take before the log stops waiting for lines: a kernel's whole buffer over a slow link. */
    const val READ_WAIT_MS = 10_000L

    /** The most last lines kept of a source for [Resume], which reads the last ones of the last time: more lines of one same time are rare. */
    private const val KEPT = 1_000
  }
}
