package casa.nerds.lookout.ui.components

import casa.nerds.lookout.navigation.LocalPane
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Recovery
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.text.txt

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
 * action is seldom needed: it stays in the menu, leaving its room to the others. A [busy] action
 * runs: dimmed, its button turns while it does.
 */
class PageAction(val label: String, val role: ActionRole, val primary: Boolean = false, val enabled: Boolean = true, val menu: Boolean = false, val busy: Boolean = false, val onClick: () -> Unit)

/**
 * The actions of a page, in one row at its bottom, above the navigation bar: where the thumb
 * is, and at the same place on every page. Reads come first, then changes, then removals, which
 * sit apart at the end in the error color. Each has a button as long as the row has room, in
 * that order; the others are in the menu at the end. [reason] says why some are dimmed,
 * [notice] what the last one did ([actionNotice]): a note when it worked or is still [working],
 * a gray note when a fact of the phone kept it [aside] (no browser), an inline notice when it
 * [failed] or did only [partial]ly what was asked. A page without
 * actions has no bar.
 */
@Composable
fun ActionBar(actions: List<PageAction>, modifier: Modifier = Modifier, reason: String? = null, notice: String? = null, failed: Boolean = false, partial: Boolean = false, working: Boolean = false, aside: Boolean = false) {
  if (actions.isEmpty()) return
  val ordered = actions.filterNot { it.menu }.sortedBy { it.role }
  val menuOnly = actions.filter { it.menu }.sortedBy { it.role }
  Column(modifier.fillMaxWidth().navigationBarsPadding()) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      notice?.let { NoticeView(actionNotice(it, failed, partial, working, aside)) }
      // In a pane the buttons gather at the end: why some are dimmed goes in the room they leave at the start.
      val beside = LocalPane.current.large
      if (!beside) reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      ActionRow(ordered, menuOnly, reason.takeIf { beside })
    }
  }
}

/**
 * The buttons of [actions] that fit the width, removals at the end, then the menu with the rest
 * and [menuOnly]. [reason] goes at the start of the row, before the buttons gathered at the end,
 * or above them where the row leaves it too little room.
 */
@Composable
private fun ActionRow(actions: List<PageAction>, menuOnly: List<PageAction>, reason: String? = null) {
  // In a pane of a large screen the buttons gather at the end, by the menu and under the hand that holds the tablet.
  val atEnd = LocalPane.current.large
  SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
    val gap = GAP.roundToPx()
    val buttons = subcompose(Slot.BUTTONS) { actions.forEach { ActionButton(it) } }.map { it.measure(Constraints()) }
    // A menu-only action keeps the menu there: a width that never fits makes the row leave it room.
    val widths = buttons.map { it.width } + if (menuOnly.isEmpty()) emptyList() else listOf(Int.MAX_VALUE / 2)
    val fitting = buttonsThatFit(widths, gap, TARGET.roundToPx(), constraints.maxWidth).coerceAtMost(buttons.size)
    // Removals stay last in the menu too.
    val inMenu = (actions.drop(fitting) + menuOnly).sortedBy { it.role }
    val more = if (inMenu.isNotEmpty()) subcompose(Slot.MORE) { MoreActions(inMenu) }.first().measure(Constraints()) else null
    val rowHeight = (buttons.take(fitting) + listOfNotNull(more)).maxOf { it.height }
    // Where the buttons gathered at the end start: the room before them holds the reason.
    val used = (more?.let { it.width + gap } ?: 0) + (0 until fitting).sumOf { buttons[it].width + gap }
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
      for (i in fitting - 1 downTo 0) {
        if (actions[i].role != ActionRole.DESTRUCTIVE) break
        end -= buttons[i].width
        buttons[i].placeRelative(end, top + (rowHeight - buttons[i].height) / 2)
        end -= gap
      }
      val leading = (0 until fitting).takeWhile { actions[it].role != ActionRole.DESTRUCTIVE }
      if (atEnd) start = (end - leading.sumOf { buttons[it].width + gap } + gap).coerceAtLeast(0)
      for (i in leading) {
        buttons[i].placeRelative(start, top + (rowHeight - buttons[i].height) / 2)
        start += buttons[i].width + gap
      }
    }
  }
}

private enum class Slot { BUTTONS, MORE, REASON }

/** The least room before the buttons for the reason to stand beside them. */
private val REASON_MIN = 160.dp

/**
 * How many buttons of [widths], from the first, fit in [max] with [gap] between them. When not
 * all do, the ones that stay leave room for the menu, [more] wide.
 */
internal fun buttonsThatFit(widths: List<Int>, gap: Int, more: Int, max: Int): Int {
  if (widths.sum() + gap * (widths.size - 1) <= max) return widths.size
  var used = more
  var count = 0
  while (count < widths.size && used + gap + widths[count] <= max) used += gap + widths[count++]
  return count
}

@Composable
private fun ActionButton(action: PageAction) {
  val modifier = Modifier.heightIn(min = TARGET)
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

private val PADDING = PaddingValues(horizontal = 16.dp, vertical = 8.dp)

/**
 * What the last action of a page answered, as a notice: a green note when it worked, a gray one
 * while what it started is still [working] or when a fact of the phone kept it [aside], red when
 * it [failed], amber when it did only [partial]ly what was asked. [text] names the action.
 */
internal fun actionNotice(text: String, failed: Boolean, partial: Boolean, working: Boolean, aside: Boolean = false): Notice =
  when {
    failed -> Notice(Cause.FAILED, txt(R.string.notice_action_failed), raw(text), tone = Tone.CRITICAL, recovery = Recovery.NONE, scope = Scope.SECTION)
    partial -> Notice(Cause.FAILED, txt(R.string.notice_action_partial), raw(text), tone = Tone.CAUTION, recovery = Recovery.NONE, scope = Scope.SECTION)
    working || aside -> Notice(Cause.INFO, raw(text), scope = Scope.SECTION)
    else -> Notice(Cause.SUCCESS, raw(text), scope = Scope.SECTION)
  }
