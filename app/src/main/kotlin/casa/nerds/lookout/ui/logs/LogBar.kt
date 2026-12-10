package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.MetricWindow
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.theme.Corners

/**
 * Where a log's controls go, by the window it is drawn in: on a phone every control is in one
 * bar at the foot of the screen, under the thumb; in a pane of a large screen the pods and
 * containers end the title row and the tools stay at the foot; in the dock, the foot of the
 * window already, they share its one header row.
 */
enum class LogPlace {
  PHONE,
  PANE,
  DOCK,
}

/** The place of the log drawn here. */
@Composable
fun logPlace(): LogPlace =
  when {
    LocalDock.current?.expanded == false -> LogPlace.DOCK
    LocalPane.current.large -> LogPlace.PANE
    else -> LogPlace.PHONE
  }

/** How the containers of a log are picked. */
enum class ContainerPick {
  /** One container: nothing to pick. */
  NONE,

  /** A chip each while they all fit their row, else [MENU]. */
  CHIPS,

  /** One chip that opens a menu of the containers. */
  MENU,
}

/** What a log has to pick from: its pods behind one chip ([pods]), its containers. */
data class LogSelector(val pods: Boolean, val containers: ContainerPick) {
  val shown: Boolean
    get() = pods || containers != ContainerPick.NONE

  companion object {
    val NONE = LogSelector(pods = false, containers = ContainerPick.NONE)
  }
}

/**
 * The selector of a log of [pods] pods (followed or not) and [containers] containers, drawn at
 * [place]. A pod's name ends in a hash, so pods are a list behind one chip; containers are few and
 * named, so each has a chip while they fit. On a phone a workload's row holds the pods chip, so
 * its containers are one chip with a short menu: never two chips opening the same list.
 */
fun logSelector(place: LogPlace, pods: Int, containers: Int): LogSelector {
  val several = pods > 1
  val pick =
    when {
      containers <= 1 -> ContainerPick.NONE
      place == LogPlace.PHONE && several -> ContainerPick.MENU
      else -> ContainerPick.CHIPS
    }
  return LogSelector(pods = several, containers = pick)
}

/**
 * The tools a log shows beside its filter and errors chip: the [clock] (live, previous run,
 * history) where there is another run or a log store, or while the log is not live; in the menu
 * ([clockInMenu]) from a font scale of [CLOCK_IN_MENU_FROM], so the filter keeps its width; and
 * Pause on a log that follows.
 */
data class LogTools(val clock: Boolean, val clockInMenu: Boolean, val pause: Boolean)

fun logTools(store: Boolean, previous: Boolean, live: Boolean, follows: Boolean, fontScale: Float): LogTools {
  val clock = store || previous || !live
  return LogTools(clock = clock, clockInMenu = clock && fontScale >= CLOCK_IN_MENU_FROM, pause = follows)
}

/** From this font scale the clock joins the menu. */
const val CLOCK_IN_MENU_FROM = 1.5f

/** Which run of a log is read. */
enum class LogRun {
  LIVE,
  PREVIOUS,
  HISTORY,
}

/**
 * What a log reads besides its live lines, the choices of its clock: [now] is the run read (with
 * its [window] for a history), [previous] names the containers that ran before (null: none did),
 * [store] the log store a history is read from (null: none). Without [live] (a pod that is gone)
 * only the history is offered.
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
)

/** The height of every control of a log's bar: the action bar's buttons, and a tap target. */
val BAR_HEIGHT = 48.dp

/**
 * The bar at the foot of a log, laid out as the page's [casa.nerds.lookout.ui.components.ActionBar]:
 * a hairline over it, the gutter of the page, 8 dp around and between its rows. It stays over the
 * gesture bar and over the keyboard when one is open.
 */
@Composable
fun LogBarFrame(content: @Composable ColumnScope.() -> Unit) {
  Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
  }
}

/**
 * A chip of the bar: what narrows the lines or picks what is read. Outlined while it narrows
 * nothing, filled once it does; [BAR_HEIGHT] high, as every control of the bar.
 */
@Composable
fun BarChip(
  selected: Boolean,
  onClick: () -> Unit,
  label: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  leadingIcon: (@Composable () -> Unit)? = null,
  opens: Boolean = false,
) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = label,
    modifier = modifier.height(BAR_HEIGHT),
    enabled = enabled,
    leadingIcon = leadingIcon,
    // A chip that opens a list or a menu says so with the chevron of what unfolds.
    trailingIcon = if (opens) { { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, modifier = Modifier.size(16.dp).rotate(90f)) } } else null,
  )
}

/**
 * A button of the bar, for what opens a menu or acts on the log (the clock, the options, Pause):
 * the tonal square of the action bar's menu. [on] fills it with the accent while the log is not
 * live, the one loud control of the bar, as the way back. [dot] says there is a run before to read.
 */
@Composable
fun BarButton(painter: Painter, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false, dot: Boolean = false, state: String? = null) {
  val icon =
    @Composable {
      BadgedBox(badge = { if (dot && !on) Badge(containerColor = MaterialTheme.colorScheme.primary) }) { Icon(painter, contentDescription = null) }
    }
  val described = Modifier.size(BAR_HEIGHT).semantics {
    contentDescription = description
    if (state != null) stateDescription = state
  }
  if (on) FilledIconButton(onClick = onClick, modifier = modifier.then(described), shape = Corners.inset) { icon() }
  else FilledTonalIconButton(onClick = onClick, modifier = modifier.then(described), shape = Corners.inset) { icon() }
}

/**
 * Errors only, as a chip that is its count: the number reads without a tap, a tap shows the
 * error lines alone. With room ([long]) it says what it counts. Read out with its state.
 */
@Composable
fun ErrorsChip(count: Int, on: Boolean, onClick: () -> Unit, long: Boolean) {
  val described = pluralStringResource(R.plurals.logs_errors_described, count, count)
  BarChip(
    selected = on,
    onClick = onClick,
    enabled = count > 0 || on,
    modifier = Modifier.semantics { contentDescription = described },
    leadingIcon = {
      if (on) Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(18.dp))
      else Icon(painterResource(R.drawable.ic_notice_failed), contentDescription = null, tint = if (count > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
    },
    label = { Text(if (long) pluralStringResource(R.plurals.logs_errors_count, count, count) else count.toString(), maxLines = 1, softWrap = false) },
  )
}

/** The clock: which run is read, in a menu of single choices; filled while the log is not live, with a dot when a container ran before. */
@Composable
fun ClockButton(time: LogTime) {
  var open by remember { mutableStateOf(false) }
  Box {
    BarButton(painterResource(R.drawable.ic_notice_stale), stringResource(R.string.logs_time), { open = true }, on = time.now != LogRun.LIVE, dot = time.previous != null, state = runName(time))
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) { TimeItems(time) { open = false } }
  }
}

/** What the clock says is read, for a screen reader. */
@Composable
private fun runName(time: LogTime): String =
  when (time.now) {
    LogRun.LIVE -> stringResource(R.string.logs_live)
    LogRun.PREVIOUS -> stringResource(R.string.logs_previous)
    LogRun.HISTORY -> stringResource(R.string.logs_history_window, time.window.label)
  }

/** The choices of the clock, in its menu or in the options menu: live, the previous run, then the windows of the store. */
@Composable
fun TimeItems(time: LogTime, close: () -> Unit) {
  if (time.live) {
    Choice(stringResource(R.string.logs_live), selected = time.now == LogRun.LIVE) {
      close()
      if (time.now != LogRun.LIVE) time.onLive()
    }
    Choice(time.previous?.let { stringResource(R.string.logs_previous_of, it) } ?: stringResource(R.string.logs_previous), selected = time.now == LogRun.PREVIOUS, enabled = time.previous != null || time.now == LogRun.PREVIOUS) {
      close()
      if (time.now != LogRun.PREVIOUS) time.onPrevious()
    }
  }
  time.store?.let { store ->
    if (time.live) HorizontalDivider()
    Text(stringResource(R.string.logs_history_of, store), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
    MetricWindow.entries.forEach { w ->
      Choice(stringResource(R.string.logs_history_window, w.label), selected = time.now == LogRun.HISTORY && time.window == w) {
        close()
        time.onHistory(w)
      }
    }
  }
}

@Composable
private fun Choice(text: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
  DropdownMenuItem(
    text = { Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis) },
    onClick = onClick,
    enabled = enabled,
    trailingIcon = if (selected) { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.logs_choice_selected), modifier = Modifier.size(20.dp)) } } else null,
  )
}
