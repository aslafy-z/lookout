package casa.nerds.lookout.ui.logs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A batch of lines that came into a followed log at [at] (uptime, ms), the [id]th, for its brief tint. */
class Arrival(val id: Long, val at: Long, private val lines: Set<Long>) {
  /** Whether [line] came in it; a line read apart since is still the same line ([LogLine.seq]). */
  operator fun contains(line: LogLine): Boolean = line.seq in lines
}

/**
 * Which batches of a live log get the tint that says lines arrived, so the log shows it is alive
 * and at what pace. Only while it is followed (a paused log's lines wait), at most [MAX_TINTED] of
 * a batch (its newest), and none while lines come faster than [MAX_RATE] a second, where a tint on
 * every batch would be noise. Markers are events, not lines, and are left out.
 */
class Arrivals {
  private var next = 0L
  private val recent = ArrayDeque<Pair<Long, Int>>()
  private val _current = MutableStateFlow<Arrival?>(null)

  /** The arrival of the last batch; null once a batch gets no tint, or another log is shown, so no older batch is tinted again. */
  val current: StateFlow<Arrival?> = _current.asStateFlow()

  /**
   * The arrival of [batch] at [nowMs], or null when it gets no tint; it becomes [current] either
   * way. A batch of markers alone is no batch of lines: the last arrival stays, still fading.
   */
  @Synchronized
  fun take(batch: List<LogLine>, nowMs: Long, following: Boolean): Arrival? {
    if (batch.all { it.marker != null }) return null
    return arrival(batch, nowMs, following).also { _current.value = it }
  }

  /** Another log is shown (a container, a run, a history): its lines did not arrive. */
  fun clear() {
    _current.value = null
  }

  private fun arrival(batch: List<LogLine>, nowMs: Long, following: Boolean): Arrival? {
    recent.addLast(nowMs to batch.size)
    while (recent.isNotEmpty() && nowMs - recent.first().first > WINDOW_MS) recent.removeFirst()
    if (!following) return null
    if (recent.sumOf { it.second } > MAX_RATE * WINDOW_MS / 1_000) return null
    val lines = batch.filter { it.marker == null }.takeLast(MAX_TINTED)
    if (lines.isEmpty()) return null
    return Arrival(++next, nowMs, lines.mapTo(HashSet()) { it.seq })
  }

  companion object {
    /** The most lines of one batch tinted: the newest of a burst say it as well as all of it. */
    const val MAX_TINTED = 40

    /** The pace, in lines a second, past which arrivals are not tinted. */
    const val MAX_RATE = 200

    /** How far back the pace is measured. */
    const val WINDOW_MS = 1_000L

    /** How long the tint of an arrival takes to fade. */
    const val FADE_MS = 800
  }
}

/**
 * Whether a log that opens with a replay of its recent lines (a Talos log) is past it, so a batch
 * that comes now arrived. The first batch of a stream never did: it is the replay, or starts it.
 * The replay is over once its stream settled and a batch comes [gapMs] after the one before (the
 * replay stopped), or [maxMs] after the first batch for a source that writes faster than that gap:
 * on a slow link the replay outlasts the settling. A stream opened again starts over ([reopened]).
 */
class OpeningReplay(private val gapMs: Long = LiveTail.SETTLE_MS, private val maxMs: Long = MAX_MS) {
  private var first: Long? = null
  private var last: Long? = null
  private var over = false

  /** Whether a batch at [nowMs] (uptime) comes after the replay, its stream [settled] or not. */
  @Synchronized
  fun over(nowMs: Long, settled: Boolean): Boolean {
    if (over) return true
    val before = last
    val since = first ?: nowMs.also { first = it }
    last = nowMs
    over = settled && before != null && (nowMs - before >= gapMs || nowMs - since >= maxMs)
    return over
  }

  /** The stream is opening again: what it sends first is a replay again. */
  @Synchronized
  fun reopened() {
    first = null
    last = null
    over = false
  }

  companion object {
    /** The longest a replay is taken to last. */
    const val MAX_MS = 10_000L
  }
}
