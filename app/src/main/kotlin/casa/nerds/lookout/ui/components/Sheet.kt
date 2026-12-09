package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
 * Every modal sheet of the app. On a phone it is Material's sheet as it is. In a window with two
 * panes it is 560 dp wide at most and opens over the pane that asked for it, so it stays by the
 * control that opened it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onDismissRequest: () -> Unit, sheetState: SheetState = rememberModalBottomSheetState(), content: @Composable ColumnScope.() -> Unit) {
  val span = LocalPane.current.span
  if (span == null) {
    ModalBottomSheet(onDismissRequest = onDismissRequest, sheetState = sheetState, content = content)
    return
  }
  val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
  val shift = sheetOffset(window, min(SHEET_MAX_WIDTH, window), span.first, span.second)
  ModalBottomSheet(onDismissRequest = onDismissRequest, modifier = Modifier.offset(x = shift), sheetState = sheetState, sheetMaxWidth = SHEET_MAX_WIDTH, content = content)
}

/**
 * Where an import was asked for, across the window, so its sheet (shown over the whole app, as a
 * config that comes from another app is) opens over that pane; null on a phone.
 */
val LocalImportSpan = staticCompositionLocalOf<MutableState<Pair<Dp, Dp>?>?> { null }
