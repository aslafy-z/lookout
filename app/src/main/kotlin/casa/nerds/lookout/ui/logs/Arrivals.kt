package casa.nerds.lookout.ui.logs

import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What tells a line apart once a log view has read it apart (its text may change): its time and pod, else its words. */
data class LineKey(val instant: Instant?, val source: String?, val text: String?) {
  companion object {
    fun of(line: LogLine) = LineKey(line.instant, line.source, line.text.takeIf { line.instant == null })
  }
}

/** A batch of lines that came into a followed log at [at] (uptime, ms), the [id]th, for its brief tint. */
class Arrival(val id: Long, val at: Long, private val keys: Set<LineKey>) {
  operator fun contains(line: LogLine): Boolean = LineKey.of(line) in keys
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

  /** The arrival of [batch] at [nowMs], or null when it gets no tint; it becomes [current] either way. */
  @Synchronized
  fun take(batch: List<LogLine>, nowMs: Long, following: Boolean): Arrival? = arrival(batch, nowMs, following).also { _current.value = it }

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
    return Arrival(++next, nowMs, lines.mapTo(HashSet(), LineKey::of))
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
