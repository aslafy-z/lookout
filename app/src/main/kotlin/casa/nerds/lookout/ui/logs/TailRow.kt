package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.theme.LookoutTheme
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.onTalos

/** What a live log's last row says of its streams. */
sealed interface TailStatus {
  /** Every stream is open; the last line came at [lastLineAt] (null: none since they opened), and the log holds [lines] or none. */
  data class Live(val lastLineAt: Instant?, val lines: Boolean) : TailStatus

  /** A person paused it: the lines that come wait, counted on Follow. */
  data object Paused : TailStatus

  /** Every stream is open again, with the [away] lines written meanwhile. */
  data class Reconnected(val away: Int) : TailStatus

  /** The one stream (or every stream) is down since [since] and being opened again. */
  data class Reconnecting(val since: Instant) : TailStatus

  /** The stream could not be opened again: [failure]. */
  data class Failed(val failure: ReadFailure) : TailStatus

  /** The container of the one source has not started, for [wait]. */
  data class Waiting(val wait: StartWait) : TailStatus

  /** The one source sends no more, for [end]. */
  data class Ended(val end: TailEnd) : TailStatus

  /** Some of the [of] sources (pods, or containers of pods) of a merged log are not live: [live] are, and [down] says how the others stand, by source. */
  data class Pods(val live: Int, val of: Int, val down: List<Pair<String, TailState>>) : TailStatus
}

/**
 * The streams the last row counts among [states]: all but those of the init containers [inits]
 * that ended well, which have no more to write, as when a log opens after them. All of them when
 * nothing else is read.
 */
internal fun counted(states: Map<String, TailState>, inits: Set<String>): Map<String, TailState> =
  states.filterNot { (source, state) -> state is TailState.Ended && endedWell(state.end) && LogStream.of(source).container in inits }.ifEmpty { states }

/** How long "Reconnected" stays before the row says "Live" again. */
const val RECONNECTED_MS = 5_000L

/**
 * The row of a live log: what its streams ([states], one per source) do now, [paused] by a
 * person (while the streams flow), a reconnect that came through
 * within [RECONNECTED_MS] of [now], whether the log holds [lines] (read before its streams
 * opened, or sent by them). Null when nothing streams (a history, a previous run).
 */
fun tailStatus(states: Map<String, TailState>, paused: Boolean, lastLineAt: Instant?, reconnected: Reconnected?, now: Instant, lines: Boolean): TailStatus? {
  if (states.isEmpty()) return null
  val streams = streamStatus(states, lastLineAt, reconnected, now, lines)
  // Paused says so while the streams flow; a stream that is down says so even then, so the two are never mistaken.
  return if (paused && (streams is TailStatus.Live || streams is TailStatus.Reconnected)) TailStatus.Paused else streams
}

private fun streamStatus(states: Map<String, TailState>, lastLineAt: Instant?, reconnected: Reconnected?, now: Instant, lines: Boolean): TailStatus {
  val all = states.values
  if (all.all { it == TailState.Live }) {
    return if (reconnected != null && Duration.between(reconnected.at, now).toMillis() < RECONNECTED_MS) TailStatus.Reconnected(reconnected.away) else TailStatus.Live(lastLineAt, lines)
  }
  val live = all.count { it == TailState.Live }
  if (states.size > 1 && live > 0) return TailStatus.Pods(live, states.size, states.filterValues { it != TailState.Live }.toList().sortedBy { it.first })
  all.filterIsInstance<TailState.Reconnecting>().minByOrNull { it.since }?.let { return TailStatus.Reconnecting(it.since) }
  all.filterIsInstance<TailState.Failed>().firstOrNull()?.let { return TailStatus.Failed(it.failure) }
  if (states.size > 1) return TailStatus.Pods(0, states.size, states.toList().sortedBy { it.first })
  return when (val one = all.single()) {
    is TailState.Waiting -> TailStatus.Waiting(one.wait)
    else -> TailStatus.Ended((one as TailState.Ended).end)
  }
}

/**
 * The last row of a live log, after its newest line: one quiet line that says whether lines
 * still come (and when the last did), that the log is paused (a tap resumes), that a stream is
 * being opened again or brought what it missed, that a container has not started and what it
 * waits for, that a source is over, or, for a stream that
 * could not be opened again, the failure with its [fixes] (Retry opens it again) where the missing
 * lines would be; a [talos] stream's failure is told as the talosconfig's. [podName] names a
 * source of a merged log shortly; with [containers] its sources are containers, a pod's or those
 * of several pods, and the row counts them so.
 */
@Composable
fun TailRow(status: TailStatus, onResume: () -> Unit, fixes: Map<Fix, () -> Unit>, talos: Boolean = false, podName: (String) -> String = { it }, containers: Boolean = false) {
  val modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 4.dp)
  when (status) {
    is TailStatus.Failed -> NoticeView(if (talos) status.failure.onTalos().toNotice(Scope.SECTION).onTalos() else status.failure.toNotice(Scope.SECTION), modifier, fixes = fixes)
    is TailStatus.Paused ->
      Row(modifier.clickable(onClick = onResume), verticalAlignment = Alignment.CenterVertically) {
        RowText(stringResource(R.string.tail_paused))
      }
    else ->
      Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        when (status) {
          is TailStatus.Live -> {
            val now by produceState(Instant.now(), status.lastLineAt) {
              while (true) {
                value = Instant.now()
                delay(1_000)
              }
            }
            HealthGlyph(Health.OK, Modifier.padding(end = 8.dp))
            RowText(status.lastLineAt?.let { stringResource(R.string.tail_live_ago, ObjectFacts.age(Duration.between(it, now))) } ?: stringResource(liveText(status)))
          }
          is TailStatus.Reconnected -> RowText(if (status.away == 0) stringResource(R.string.tail_reconnected) else pluralStringResource(R.plurals.tail_reconnected_away, status.away, status.away))
          is TailStatus.Reconnecting -> RowText(stringResource(R.string.tail_reconnecting, LogLine.clock(status.since)))
          is TailStatus.Waiting -> {
            if (status.wait.reason != null) HealthGlyph(Health.WARN, Modifier.padding(end = 8.dp))
            RowText(waitText(status.wait))
          }
          is TailStatus.Ended -> {
            // A container that ended well is what was expected: no glyph.
            if (!endedWell(status.end)) HealthGlyph(Health.WARN, Modifier.padding(end = 8.dp))
            RowText(endText(status.end))
          }
          is TailStatus.Pods -> {
            when {
              status.down.any { (_, s) -> s is TailState.Failed || s is TailState.Waiting && s.wait.reason != null || s is TailState.Ended && !endedWell(s.end) } -> HealthGlyph(Health.WARN, Modifier.padding(end = 8.dp))
              status.live > 0 -> HealthGlyph(Health.OK, Modifier.padding(end = 8.dp))
            }
            // A few sources down are named; more are counted by how they stand, so the row stays one quiet line.
            val down =
              if (status.down.size <= NAMED_DOWN) status.down.map { (pod, state) -> downText(state, podName(pod)) }.joinToString(" · ")
              else status.down.groupBy { downCount(it.second) }.map { (plural, of) -> pluralStringResource(plural, of.size, of.size) }.joinToString(" · ")
            RowText(stringResource(if (containers) R.string.tail_containers_live else R.string.tail_pods_live, status.live, status.of, down))
          }
        }
      }
  }
}

/**
 * What a live row says: the age of the last line its streams sent, else that it waits for new
 * lines under the ones read before the streams opened, else that the log has no line at all.
 */
internal fun liveText(status: TailStatus.Live): Int =
  when {
    status.lastLineAt != null -> R.string.tail_live_ago
    status.lines -> R.string.tail_live_waiting
    else -> R.string.tail_live
  }

@Composable
private fun endText(end: TailEnd): String =
  when (end) {
    TailEnd.Deleted -> stringResource(R.string.tail_pod_deleted)
    TailEnd.Closed -> stringResource(R.string.tail_stream_ended)
    is TailEnd.Exited ->
      when {
        end.code != null && end.at != null -> stringResource(R.string.tail_exited_code_at, end.code, LogLine.clock(end.at))
        end.code != null -> stringResource(R.string.tail_exited_code, end.code)
        else -> stringResource(R.string.tail_exited)
      }
  }

@Composable
private fun waitText(wait: StartWait): String =
  when {
    wait.on != null && wait.reason != null -> stringResource(R.string.tail_waiting_on_failing, wait.on, wait.reason)
    wait.on != null -> stringResource(R.string.tail_waiting_on, wait.on)
    wait.reason != null -> stringResource(R.string.tail_waiting_failing, wait.reason)
    else -> stringResource(R.string.tail_waiting)
  }

/** How many sources down the last row names; past them it counts them. */
private const val NAMED_DOWN = 2

/**
 * How the streams of [states] of one [pod] stand together, for its chip: failed when one failed;
 * over when all are, ended in error when one did.
 */
internal fun podState(states: Map<String, TailState>, pod: String): TailState? {
  val mine = states.filterKeys { LogStream.of(it).pod == pod }.values
  mine.firstOrNull { it is TailState.Failed }?.let { return it }
  if (mine.isEmpty() || mine.any { it !is TailState.Ended }) return null
  return mine.firstOrNull { !endedWell((it as TailState.Ended).end) } ?: mine.first()
}

/** A container that exited with code 0: the end of a run that went as expected. */
internal fun endedWell(end: TailEnd): Boolean = end is TailEnd.Exited && end.code == 0

private fun downCount(state: TailState): Int =
  when (state) {
    is TailState.Reconnecting -> R.plurals.tail_count_reconnecting
    is TailState.Failed -> R.plurals.tail_count_failed
    is TailState.Waiting -> R.plurals.tail_count_waiting
    is TailState.Ended -> if (state.end == TailEnd.Deleted) R.plurals.tail_count_deleted else R.plurals.tail_count_ended
    TailState.Live -> R.plurals.tail_count_ended
  }

@Composable
private fun downText(state: TailState, name: String): String =
  when (state) {
    is TailState.Reconnecting -> stringResource(R.string.tail_pod_reconnecting, name)
    is TailState.Failed -> stringResource(R.string.tail_pod_failed, name)
    is TailState.Waiting -> podWaitText(state.wait, name)
    is TailState.Ended -> stringResource(if (state.end == TailEnd.Deleted) R.string.tail_pod_deleted_short else R.string.tail_pod_ended, name)
    TailState.Live -> stringResource(R.string.tail_pod_ended, name)
  }

@Composable
private fun podWaitText(wait: StartWait, name: String): String =
  when {
    wait.on != null && wait.reason != null -> stringResource(R.string.tail_pod_waiting_on_failing, name, wait.on, wait.reason)
    wait.on != null -> stringResource(R.string.tail_pod_waiting_on, name, wait.on)
    wait.reason != null -> stringResource(R.string.tail_pod_waiting_failing, name, wait.reason)
    else -> stringResource(R.string.tail_pod_waiting, name)
  }

@Composable
private fun RowText(text: String) {
  Text(text, style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary)
}
