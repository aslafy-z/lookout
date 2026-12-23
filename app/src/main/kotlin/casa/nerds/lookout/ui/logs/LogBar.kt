package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.ui.theme.NO_LIGATURES
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.clearAndSetSemantics
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.theme.Corners

/**
 * Where a log's controls go, by the window it is drawn in: on a phone every control is in one
 * bar at the foot of the screen, under the thumb; in a pane of a large screen the pods and
 * containers end the title row and the tools stay at the foot; in the dock, the foot of the
 * window already, they share its header row, or two rows under it when the dock is narrow.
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
 * its containers are one chip with a short menu: never two chips opening the same list. A pod
 * shown [alone] keeps the pods chip, the way back to the others, even once it is the last one.
 */
fun logSelector(place: LogPlace, pods: Int, containers: Int, alone: Boolean = false): LogSelector {
  val several = pods > 1 || alone
  val pick =
    when {
      containers <= 1 -> ContainerPick.NONE
      place == LogPlace.PHONE && several -> ContainerPick.MENU
      else -> ContainerPick.CHIPS
    }
  return LogSelector(pods = several, containers = pick)
}

/**
 * The tools a log shows beside its filter and errors chip: Pause on a log that follows, Follow
 * once it is paused; on one that does not (a previous run, a history, a file) and has [lines], the
 * square to its [newest] line, always there so the bar does not move as the lines scroll. Every
 * log has "Oldest line" at the end of its menu.
 */
data class LogTools(val pause: Boolean, val newest: Boolean = false)

fun logTools(follows: Boolean, lines: Boolean = false): LogTools = LogTools(pause = follows, newest = !follows && lines)

/**
 * The count Follow says of the lines that wait: [count] of them, or [count] and [more] once as many
 * wait as a log keeps; [shown] is what the button draws, at most [ERRORS_SHORT_MAX] and more, as
 * the errors chip, so it keeps its width; a screen reader hears [count].
 */
data class WaitCount(val count: Int, val more: Boolean) {
  val shown: Int
    get() = minOf(count, ERRORS_SHORT_MAX)

  val shownMore: Boolean
    get() = more || count > ERRORS_SHORT_MAX
}

/** How Follow counts [held] lines waiting, [max] kept at most (the oldest go past it): none without one. */
fun waitCount(held: Int, max: Int = LogOpening.MAX_LINES): WaitCount? = if (held <= 0) null else WaitCount(minOf(held, max), held >= max)

/** The height of every control of a log's bar: the action bar's buttons, and a tap target. */
val BAR_HEIGHT = 48.dp

/**
 * The bar at the foot of a log, laid out as the page's [casa.nerds.lookout.ui.components.ActionBar]:
 * a hairline over it, the gutter of the page, 8 dp around and between its rows. It stays over the
 * gesture bar and right over the keyboard when one is open, whether a bar of tabs is under the
 * page or not.
 */
@Composable
fun LogBarFrame(content: @Composable ColumnScope.() -> Unit) {
  Column(Modifier.fillMaxWidth().keyboardPadding(navigationBar = true)) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
  }
}

/**
 * A chip of the bar: what narrows the lines or picks what is read. Outlined while it narrows
 * nothing; filled once it does, led by a check, so "on" never rests on the fill alone; [BAR_HEIGHT]
 * high, as every control of the bar. One that [opens] a list or a menu ends with the chevron of
 * what unfolds and is read out as a drop-down named [opens], with [state] for what it holds;
 * any other is a filter, checked or not, with [state] in words where checked alone would mislead.
 * [mark] leads a chip at rest (a pod's color, its glyph).
 */
@Composable
fun BarChip(
  selected: Boolean,
  onClick: () -> Unit,
  label: @Composable () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  mark: (@Composable () -> Unit)? = null,
  opens: String? = null,
  state: String? = null,
) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = label,
    // Set outside the chip's own semantics, so it names a drop-down rather than a check box.
    modifier = modifier.height(BAR_HEIGHT).then(
      if (opens == null && state == null) Modifier
      else
        Modifier.semantics {
          if (opens != null) {
            role = Role.DropdownList
            contentDescription = opens
          }
          if (state != null) stateDescription = state
        }
    ),
    enabled = enabled,
    leadingIcon = if (selected) { { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(CHIP_ICON)) } } else mark,
    trailingIcon = if (opens != null) { { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, modifier = Modifier.size(CHIP_ICON).rotate(90f)) } } else null,
  )
}

/** The most errors the short label counts: past it, "999+", so the chip keeps its width. */
private const val ERRORS_SHORT_MAX = 999

/** The size of an icon in a chip, as in a row or a button. */
private val CHIP_ICON = 20.dp

/**
 * A button of the bar, for what opens a menu or acts on the log (the options, Pause): the tonal
 * square of the action bar's menu. [on] fills it with the accent, the one loud control of the bar:
 * Follow, once the log is paused.
 */
@Composable
fun BarButton(painter: Painter, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false, enabled: Boolean = true) {
  // The squares keep the action bar's 24 dp icon, as its menu does.
  val icon = @Composable { Icon(painter, contentDescription = null) }
  val described = Modifier.size(BAR_HEIGHT).semantics { contentDescription = description }
  if (on) FilledIconButton(onClick = onClick, modifier = modifier.then(described), enabled = enabled, shape = Corners.inset) { icon() }
  else FilledTonalIconButton(onClick = onClick, modifier = modifier.then(described), enabled = enabled, shape = Corners.inset) { icon() }
}

/**
 * Follow, on a live log that is paused: the one loud control of the bar, filled with the accent,
 * its arrow then the count of the lines that wait ("↓ 42", "↓ 999+" past it), as wide as it is and
 * [BAR_HEIGHT] high at any font scale, read out as "Follow, 42 new lines" ("2,000+" once as many
 * wait as a log keeps). With no line waiting,
 * the square alone.
 */
@Composable
fun FollowButton(held: Int, onClick: () -> Unit) {
  val count = waitCount(held) ?: return BarButton(painterResource(R.drawable.ic_follow), stringResource(R.string.logs_follow), onClick, on = true)
  val words = if (count.shownMore) stringResource(R.string.logs_waiting_many, count.shown) else stringResource(R.string.logs_waiting, count.shown)
  val heard = if (count.more) stringResource(R.string.logs_waiting_many, count.count) else stringResource(R.string.logs_waiting, count.count)
  val described = pluralStringResource(R.plurals.logs_follow_waiting, count.count, heard)
  Button(
    onClick = onClick,
    modifier = Modifier.height(BAR_HEIGHT).widthIn(min = BAR_HEIGHT).semantics { contentDescription = described },
    // The height is the bar's: no padding over or under the count, which keeps one line at a large font.
    contentPadding = PaddingValues(horizontal = 12.dp),
  ) {
    // The square's arrow, at its size: the button is Follow grown by its count.
    Icon(painterResource(R.drawable.ic_follow), contentDescription = null)
    Spacer(Modifier.width(8.dp))
    // Figures of one width: the button does not move a little at each count.
    Text(words, maxLines = 1, softWrap = false, style = LocalTextStyle.current.copy(fontFeatureSettings = "'tnum', $NO_LIGATURES"), modifier = Modifier.clearAndSetSemantics {})
  }
}

/**
 * Errors only, as a chip that is its count: the error glyph names it, the number reads without a
 * tap, a tap shows the error lines alone. With room ([long]) it says what it counts. A count takes
 * no status color: the glyph stays in the chip's text color, the error lines carry the red. Read
 * out with its state.
 */
@Composable
fun ErrorsChip(count: Int, on: Boolean, onClick: () -> Unit, long: Boolean) {
  val described = pluralStringResource(R.plurals.logs_errors_described, count, count)
  BarChip(
    selected = on,
    onClick = onClick,
    enabled = count > 0 || on,
    modifier = Modifier.semantics { contentDescription = described },
    label = {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(painterResource(R.drawable.ic_log_errors), contentDescription = null, modifier = Modifier.size(CHIP_ICON))
        Text(if (long) pluralStringResource(R.plurals.logs_errors_count, count, count) else if (count > ERRORS_SHORT_MAX) stringResource(R.string.logs_errors_many, ERRORS_SHORT_MAX) else count.toString(), maxLines = 1, softWrap = false)
      }
    },
  )
}
