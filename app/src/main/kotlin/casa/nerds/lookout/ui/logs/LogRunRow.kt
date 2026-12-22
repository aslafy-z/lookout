package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.ui.components.windowName
import casa.nerds.lookout.ui.theme.Corners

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

/** The windows with a word: a shorter one shows little more than the live log does, and [LogTime.onPickWindow] takes any other. */
private val WINDOWS = listOf(MetricWindow.HOUR, MetricWindow.HOURS_6, MetricWindow.DAY, MetricWindow.WEEK)

/**
 * What a log reads, one word each over its lines, one of them always on: live, the previous run
 * of a container that ran before, the last windows of the log store and the one the reader picked
 * with the calendar. Live, the way back from the others, and the calendar stay in place at the two
 * ends; the words between them scroll where they do not fit. A log that is gone has no live and no
 * previous run.
 */
@Composable
fun RunRow(time: LogTime, modifier: Modifier = Modifier) {
  val history = time.now == LogRun.HISTORY
  Row(modifier.padding(start = 16.dp, end = 4.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
    if (time.live) {
      val live = stringResource(R.string.logs_live)
      RunWord(live, live, time.now == LogRun.LIVE, time.onLive)
    }
    Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState())) {
      if (time.live && (time.previous != null || time.now == LogRun.PREVIOUS)) {
        val previous = stringResource(R.string.logs_previous)
        RunWord(previous, time.previous?.let { stringResource(R.string.logs_previous_of, it) } ?: previous, time.now == LogRun.PREVIOUS, time.onPrevious)
      }
      if (time.store != null) {
        WINDOWS.forEach { w -> RunWord(w.label, windowName(w), history && w == time.window) { time.onHistory(w) } }
        // A window with no word of its own says its clock times; a tap on it picks again.
        if (history && time.window !in WINDOWS) RunWord(time.window.label, windowName(time.window), true, time.onPickWindow)
      }
    }
    if (time.store != null)
      IconButton(onClick = time.onPickWindow) { Icon(painterResource(R.drawable.ic_calendar), contentDescription = stringResource(R.string.range_pick), modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

/**
 * A choice of the row, [described] to a screen reader. The one that is [on] has a pill, the same
 * width as without, and is scrolled into view; the whole height of the row takes the tap.
 */
@Composable
private fun RunWord(label: String, described: String, on: Boolean, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val touches = remember { MutableInteractionSource() }
  val view = remember { BringIntoViewRequester() }
  LaunchedEffect(on, label) { if (on) view.bringIntoView() }
  Box(
    Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).bringIntoViewRequester(view).selectable(selected = on, interactionSource = touches, indication = null, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = described },
    contentAlignment = Alignment.Center,
  ) {
    Box(
      Modifier.heightIn(min = 32.dp).clip(Corners.pill).background(if (on) colors.secondaryContainer else Color.Transparent).indication(touches, ripple()).padding(horizontal = 12.dp, vertical = 4.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) colors.onSecondaryContainer else colors.onSurfaceVariant, maxLines = 1, softWrap = false)
    }
  }
}
