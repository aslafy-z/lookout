package casa.nerds.lookout.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.DpSize

/**
 * Marks [content] as data: text read from a cluster or a machine (a name shown as a page's
 * subject, a field's value, a message, YAML, a log line, shell output). A long press selects it
 * and the selection copies. Text outside a [Selectable] is not selectable: buttons, chips, tabs,
 * titles, field labels, hints, and the rows and cards that open something on a tap.
 *
 * A selection stays inside one [Selectable], so a block read as a whole (the lines of a log, a
 * message under its reason) shares one. A long press anywhere inside starts a selection on the
 * nearest text, so a label or a button sits outside it: a labelled value wraps the value alone.
 * The press has to be on the block itself: touches are not widened to the minimum touch target
 * here, which would have a short value take the long press meant for the label above it.
 *
 * A selection lasts while its block holds the focus: selecting elsewhere drops it, and so does
 * a tap outside the block under [dropsSelectionOnTapOutside].
 *
 * With [enabled] false the content is laid out the same way and is not selectable, for a row
 * that is data only while a tap on it opens nothing.
 */
@Composable
fun Selectable(modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
  if (!enabled) {
    Box(modifier, propagateMinConstraints = true) { content() }
    return
  }
  val view = LocalViewConfiguration.current
  val exact = remember(view) { object : ViewConfiguration by view { override val minimumTouchTargetSize = DpSize.Zero } }
  val focus = LocalFocusManager.current
  var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
  val held = remember(focus) { HeldSelection({ place }) { focus.clearFocus() } }
  DisposableEffect(held) { onDispose { heldSelections -= held } }
  CompositionLocalProvider(LocalViewConfiguration provides exact) {
    SelectionContainer(modifier.onGloballyPositioned { place = it }.onFocusChanged { if (it.hasFocus) heldSelections += held else heldSelections -= held }, content)
  }
}

/**
 * A marker in a stream of selectable lines (how many lines were cut, where a history starts): a
 * selection running across the lines skips it.
 */
@Composable
fun NotSelectable(content: @Composable () -> Unit) = DisableSelection(content)

/**
 * A tap anywhere under this, outside the [Selectable] that holds a selection, drops the
 * selection, whatever else the tap does. A drag (a scroll) leaves it. On the root of each
 * window that shows selectable text: the app, and a sheet.
 */
fun Modifier.dropsSelectionOnTapOutside(): Modifier = composed {
  var host by remember { mutableStateOf<LayoutCoordinates?>(null) }
  onGloballyPositioned { host = it }
    .pointerInput(Unit) {
      awaitEachGesture {
        // Watched on the way down to the children, and never consumed: the tap does what it did.
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var moved = false
        do {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          val change = event.changes.firstOrNull { it.id == down.id }
          if (change != null && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
        } while (event.changes.any { it.pressed })
        val here = host?.takeIf { it.isAttached }
        if (!moved && here != null && heldSelections.isNotEmpty()) {
          val at = here.localToWindow(down.position)
          val window = here.findRootCoordinates()
          heldSelections.toList().forEach { held ->
            val place = held.place()?.takeIf { it.isAttached } ?: return@forEach
            if (place.findRootCoordinates() === window && !place.boundsInWindow().contains(at)) held.drop()
          }
        }
      }
    }
}

/** A [Selectable] that holds the focus, so maybe a selection: where it is, and how to take both away. */
private class HeldSelection(val place: () -> LayoutCoordinates?, val drop: () -> Unit)

/** Touched on the main thread only. */
private val heldSelections = mutableSetOf<HeldSelection>()
