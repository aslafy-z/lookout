package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.store.StoredCluster

/** The handle of a sheet in the cluster's color: twice Material's width, so the color reads. */
private val MARKED_HANDLE = 64.dp

/** The widest a sheet gets: its 56 dp button stays a button, not a bar across a tablet. */
private val SHEET_MAX_WIDTH = 560.dp

/**
 * How far from the middle of a [window] wide window a sheet of [width] stands to be over the pane
 * from [start] to [end], without leaving the window. A window without room for two sheets side by
 * side, where a pane narrower than the sheet would push it against an edge, has it in its middle.
 */
internal fun sheetOffset(window: Dp, width: Dp, start: Dp, end: Dp): Dp {
  if (end - start < width && window < width * 2) return 0.dp
  val room = ((window - width) / 2).coerceAtLeast(0.dp)
  return ((start + end) / 2 - window / 2).coerceIn(-room, room)
}

/**
 * The half of a [window] wide window parted by a vertical fold from [fold]`.first` to
 * [fold]`.second` that holds the pane from [start] to [end]: a sheet there never crosses the fold.
 */
internal fun foldHalf(window: Dp, start: Dp, end: Dp, fold: Pair<Dp, Dp>): Pair<Dp, Dp> =
  if ((start + end) / 2 < (fold.first + fold.second) / 2) 0.dp to fold.first else fold.second to window

/**
 * What opens over a pane is as wide as itself, not as the pane: from a compact list, a sheet or a
 * dialog still draws its [content] whole.
 */
@Composable
internal fun OverPane(content: @Composable () -> Unit) {
  CompositionLocalProvider(LocalPane provides LocalPane.current.copy(compact = false), content = content)
}

/**
 * Every modal sheet of the app. On a phone it is Material's sheet as it is. In a window with two
 * panes it is 560 dp wide at most and opens over the pane that asked for it, so it stays by the
 * control that opened it. On a vertical fold it keeps to the half of that pane, at most as wide.
 * A sheet that changes a cluster takes that cluster's color on its handle ([marked]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onDismissRequest: () -> Unit, sheetState: SheetState = rememberBottomSheetState(SheetValue.Hidden), marked: StoredCluster? = null, content: @Composable ColumnScope.() -> Unit) {
  val pane = LocalPane.current
  val span = pane.span
  val fill = fillOf(marked)
  val handle: @Composable () -> Unit = { if (fill != null) BottomSheetDefaults.DragHandle(width = MARKED_HANDLE, color = fill) else BottomSheetDefaults.DragHandle() }
  if (span == null) {
    UnderLock { OverPane { ModalBottomSheet(onDismissRequest = onDismissRequest, sheetState = sheetState, dragHandle = handle, content = content) } }
    return
  }
  val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
  val (start, end) = pane.fold?.let { foldHalf(window, span.first, span.second, it) } ?: span
  val width = min(SHEET_MAX_WIDTH, if (pane.fold != null) end - start else window)
  val shift = if (pane.fold != null) (start + end) / 2 - window / 2 else sheetOffset(window, width, start, end)
  UnderLock { OverPane { ModalBottomSheet(onDismissRequest = onDismissRequest, modifier = Modifier.offset(x = shift), sheetState = sheetState, sheetMaxWidth = width, dragHandle = handle, content = content) } }
}

/**
 * Where an import was asked for, across the window, so its sheet (shown over the whole app, as a
 * config that comes from another app is) opens over that pane, or in its half of a fold; null on
 * a phone.
 */
val LocalImportSpan = staticCompositionLocalOf<MutableState<Pair<Dp, Dp>?>?> { null }
