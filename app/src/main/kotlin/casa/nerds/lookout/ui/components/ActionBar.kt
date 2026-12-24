package casa.nerds.lookout.ui.components

import casa.nerds.lookout.navigation.LocalPane
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import casa.nerds.lookout.ui.components.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import casa.nerds.lookout.ui.components.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Notice

/** What an action does, which sets its place in an [ActionBar]: reads first, removals last. */
enum class ActionRole {
  /** Opens or reads something again: logs, a shell, a refresh. */
  READ,

  /** Changes something that can be changed back: restart, scale, sync, suspend. */
  CHANGE,

  /** Removes something. */
  DESTRUCTIVE,
}

/**
 * One action of a page. [primary] marks the one the page is most opened for; a page has at most
 * one. An action that cannot run now is not [enabled]: it stays in its place, dimmed. A [menu]
 * action is seldom needed: it keeps a button while the row has room, and is the first to go in the
 * menu when the row is short. A [folded] one is always in the menu, whatever the room. A [busy]
 * action runs: dimmed, its button turns while it does. A [refused] one, dimmed too, is not allowed
 * to the credentials.
 */
class PageAction(
  val label: String,
  val role: ActionRole,
  val primary: Boolean = false,
  enabled: Boolean = true,
  val menu: Boolean = false,
  val folded: Boolean = false,
  val busy: Boolean = false,
  val refused: Boolean = false,
  val onClick: () -> Unit,
) {
  val enabled = enabled && !refused
}

/**
 * The actions of a page, in one row at its bottom, above the navigation bar: where the thumb
 * is, and at the same place on every page. Reads come first, then changes, then removals, which
 * sit apart at the end in the error color. Each has a button while they all fit; otherwise the
 * ones that do not fit go in the menu at the end, [PageAction.menu] ones first, each from the end of
 * the row, after the [PageAction.folded] ones ([buttonsThatFit]). Every control of the bar is [TARGET] high at any font scale. [reason] says why some are dimmed,
 * [notice] what the last one answered ([casa.nerds.lookout.data.ActionNotices]), with the [fixes] the page can do for it.
 * A page without actions has no bar.
 */
@Composable
fun ActionBar(actions: List<PageAction>, modifier: Modifier = Modifier, reason: String? = null, notice: Notice? = null, fixes: Map<Fix, () -> Unit> = emptyMap()) {
  if (actions.isEmpty()) return
  val ordered = actions.sortedBy { it.role }
  Column(modifier.fillMaxWidth().navigationBarsPadding()) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      notice?.let { NoticeView(it, fixes = fixes) }
      // In a pane the buttons gather at the end: why some are dimmed goes in the room they leave at the start.
      val beside = LocalPane.current.large
      if (!beside) reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      ActionRow(ordered, reason.takeIf { beside })
    }
  }
}

/**
 * The buttons of [actions] that fit the width, removals at the end, then the menu with the rest.
 * [reason] goes at the start of the row, before the buttons gathered at the end, or above them
 * where the row leaves it too little room.
 */
@Composable
private fun ActionRow(actions: List<PageAction>, reason: String? = null) {
  // In a pane of a large screen the buttons gather at the end, by the menu and under the hand that holds the tablet.
  val atEnd = LocalPane.current.large
  SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
    val gap = GAP.roundToPx()
    val measured = subcompose(Slot.BUTTONS) { actions.forEach { ActionButton(it) } }.map { it.measure(Constraints()) }
    val keeps = buttonsThatFit(measured.map { it.width }, actions.map { it.menu }, gap, TARGET.roundToPx(), constraints.maxWidth, actions.map { it.folded })
    val shown = actions.indices.filter { keeps[it] }
    // Removals stay last in the menu too.
    val inMenu = actions.filterIndexed { i, _ -> !keeps[i] }
    val more = if (inMenu.isNotEmpty()) subcompose(Slot.MORE) { MoreActions(inMenu) }.first().measure(Constraints()) else null
    val rowHeight = (shown.map { measured[it] } + listOfNotNull(more)).maxOf { it.height }
    // Where the buttons gathered at the end start: the room before them holds the reason.
    val used = (more?.let { it.width + gap } ?: 0) + shown.sumOf { measured[it].width + gap }
    val room = constraints.maxWidth - used
    val inline = room >= REASON_MIN.roundToPx()
    val said = reason?.let { r -> subcompose(Slot.REASON) { Text(r, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (inline) 3 else Int.MAX_VALUE) }.first().measure(Constraints(maxWidth = if (inline) room else constraints.maxWidth)) }
    val above = if (said != null && !inline) said.height + gap else 0
    val height = maxOf(rowHeight, if (inline) said?.height ?: 0 else 0) + above
    layout(constraints.maxWidth, height) {
      said?.placeRelative(0, if (inline) (height - said.height) / 2 else 0)
      val top = above + (height - above - rowHeight) / 2
      var start = 0
      var end = constraints.maxWidth
      more?.let {
        end -= it.width
        it.placeRelative(end, top + (rowHeight - it.height) / 2)
        end -= gap
      }
      val removals = shown.filter { actions[it].role == ActionRole.DESTRUCTIVE }
      for (i in removals.reversed()) {
        end -= measured[i].width
        measured[i].placeRelative(end, top + (rowHeight - measured[i].height) / 2)
        end -= gap
      }
      val leading = shown - removals.toSet()
      if (atEnd) start = (end - leading.sumOf { measured[it].width + gap } + gap).coerceAtLeast(0)
      for (i in leading) {
        measured[i].placeRelative(start, top + (rowHeight - measured[i].height) / 2)
        start += measured[i].width + gap
      }
    }
  }
}

private enum class Slot { BUTTONS, MORE, REASON }

/** The least room before the buttons for the reason to stand beside them. */
private val REASON_MIN = 160.dp

/**
 * Which of the buttons of [widths], in the order of the row, keep their place in [max] with [gap]
 * between them. All do while they fit. Otherwise buttons go in the menu, [more] wide, until the
 * rest fit next to it: the [seldom] ones first, then the others, each from the end of the row, so
 * a later button never stays while the one before it of the same kind goes. The [folded] ones are
 * in the menu from the start, so it is there and takes its room.
 */
internal fun buttonsThatFit(widths: List<Int>, seldom: List<Boolean>, gap: Int, more: Int, max: Int, folded: List<Boolean> = widths.map { false }): List<Boolean> {
  val keeps = MutableList(widths.size) { !folded[it] }
  fun row() = widths.indices.filter { keeps[it] }.let { kept -> kept.sumOf { widths[it] } + gap * (kept.size - 1).coerceAtLeast(0) }
  if (folded.none { it } && row() <= max) return keeps
  val (first, last) = widths.indices.filter { keeps[it] }.reversed().partition { seldom[it] }
  val folds = first + last
  for (i in folds) {
    if (keeps.none { it } || row() + gap + more <= max) break
    keeps[i] = false
  }
  return keeps
}

@Composable
private fun ActionButton(action: PageAction) {
  // One height at any font scale, as the log's bar: a larger label makes the button wider, never taller.
  val modifier = Modifier.height(TARGET)
  val label =
    @Composable {
      if (action.busy) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(16.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
      Text(action.label, maxLines = 1, softWrap = false)
    }
  val enabled = action.enabled && !action.busy
  when {
    action.role == ActionRole.DESTRUCTIVE ->
      OutlinedButton(
        onClick = action.onClick,
        enabled = enabled,
        modifier = modifier,
        contentPadding = PADDING,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        border = BorderStroke(1.dp, if (enabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant),
      ) { label() }
    action.primary -> Button(onClick = action.onClick, enabled = enabled, modifier = modifier, contentPadding = PADDING) { label() }
    else -> FilledTonalButton(onClick = action.onClick, enabled = enabled, modifier = modifier, contentPadding = PADDING) { label() }
  }
}

@Composable
private fun MoreActions(actions: List<PageAction>) {
  var open by remember { mutableStateOf(false) }
  Box {
    FilledTonalIconButton(onClick = { open = true }, modifier = Modifier.size(TARGET), shape = Corners.inset) {
      Icon(painterResource(R.drawable.ic_more), contentDescription = stringResource(R.string.actions_more))
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      actions.forEach { action ->
        DropdownMenuItem(
          text = { Text(action.label) },
          enabled = action.enabled && !action.busy,
          colors = if (action.role == ActionRole.DESTRUCTIVE) MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error) else MenuDefaults.itemColors(),
          onClick = {
            open = false
            action.onClick()
          },
        )
      }
    }
  }
}

private val TARGET = 48.dp

private val GAP = 8.dp

private val PADDING = PaddingValues(horizontal = 16.dp)
