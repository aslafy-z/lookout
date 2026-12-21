package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.ui.components.windowName

/** Which run of a log is read. */
enum class LogRun {
  LIVE,
  PREVIOUS,
  HISTORY,
}

/**
 * What a log reads besides its live lines, the choices of its [RunRow]: [now] is the run read
 * (with its [window] for a history), [previous] names the containers that ran before (null: none
 * did), [store] the log store a history is read from (null: none). Without [live] (a pod that is
 * gone) only the history is offered.
 */
class LogTime(
  val now: LogRun,
  val window: MetricWindow,
  val previous: String?,
  val store: String?,
  val live: Boolean,
  val onLive: () -> Unit,
  val onPrevious: () -> Unit,
  val onHistory: (MetricWindow) -> Unit,
  /** Opens [casa.nerds.lookout.ui.components.PickWindowDialog]; the screen holds it, so it outlives a scroll of the row that asked. */
  val onPickWindow: () -> Unit,
) {
  /** Whether there is something to choose: a run before, a store, or live to go back to. */
  val choice: Boolean
    get() = store != null || previous != null || now != LogRun.LIVE
}

/** The windows with a chip: a shorter one shows little more than the live log does, and [LogTime.onPickWindow] takes any other. */
private val WINDOWS = listOf(MetricWindow.HOUR, MetricWindow.HOURS_6, MetricWindow.DAY, MetricWindow.WEEK)

/**
 * What a log reads in place of its live lines, one tap each, over them: the previous run of a
 * container that ran before, always first so it is always in view, then the last windows of the
 * log store and one the reader picks. None is on while the log is live; the one that is has a
 * cross, and a second tap goes back to live.
 */
@Composable
fun RunRow(time: LogTime, modifier: Modifier = Modifier) {
  val history = time.now == LogRun.HISTORY
  val back = time.onLive.takeIf { time.live }
  // Not a lazy row, which would keep the first window in place when the previous run, known after the store, joins before it: that chip would be out of view.
  Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    if (time.live && (time.previous != null || time.now == LogRun.PREVIOUS))
      RunChip(stringResource(R.string.logs_previous), time.previous?.let { stringResource(R.string.logs_previous_of, it) }, time.now == LogRun.PREVIOUS, back, time.onPrevious)
    if (time.store != null) {
      WINDOWS.forEach { w -> RunChip(w.label, windowName(w), history && w == time.window, back) { time.onHistory(w) } }
      // The window picked, when it is on no chip of its own: its clock times, and a tap on it goes back as on the others.
      val own = history && time.window !in WINDOWS
      RunChip(if (own) time.window.label else stringResource(R.string.logs_custom), if (own) windowName(time.window) else stringResource(R.string.range_pick), own, back, time.onPickWindow)
    }
  }
}

/** A choice of the row, [described] to a screen reader; once [on], a tap calls [back], null where there is no live log to go back to. */
@Composable
private fun RunChip(label: String, described: String?, on: Boolean, back: (() -> Unit)?, onClick: () -> Unit) {
  FilterChip(
    selected = on,
    onClick = { if (!on) onClick() else back?.invoke() },
    modifier = Modifier.heightIn(min = 48.dp).semantics { if (described != null) contentDescription = described },
    label = { Text(label, maxLines = 1, softWrap = false) },
    trailingIcon = if (on && back != null) { { Icon(painterResource(R.drawable.ic_close), contentDescription = null, modifier = Modifier.size(20.dp)) } } else null,
  )
}
