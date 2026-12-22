package casa.nerds.lookout.ui.components

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import casa.nerds.lookout.navigation.LocalPane

/**
 * A question in a dialog. Without a fold it is Material's dialog, in the middle of the window. On
 * a vertical fold the panes part on it keeps to the half that holds the pane that asked
 * ([foldHalf]), as a sheet does, so it never crosses the hinge.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaneDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit, dismissButton: @Composable (() -> Unit)? = null, title: @Composable (() -> Unit)? = null, text: @Composable (() -> Unit)? = null) {
  val pane = LocalPane.current
  val span = pane.span
  val fold = pane.fold
  if (span == null || fold == null) {
    UnderLock { OverPane { AlertDialog(onDismissRequest = onDismissRequest, confirmButton = confirmButton, dismissButton = dismissButton, title = title, text = text) } }
    return
  }
  val window = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
  val (start, end) = foldHalf(window, span.first, span.second, fold)
  // The dialog window takes the whole screen, so the card can stand in its half; a tap beside the card dismisses it.
  UnderLock {
    Dialog(onDismissRequest, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false)) {
      Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().pointerInput(onDismissRequest) { detectTapGestures { onDismissRequest() } })
        Box(Modifier.fillMaxHeight().offset(x = start).width(end - start).safeDrawingPadding().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
          // A screen reader names it a dialog, as Material's.
          val dialog = stringResource(R.string.dialog_pane)
          Surface(Modifier.widthIn(min = 280.dp, max = 560.dp).semantics { paneTitle = dialog }, shape = AlertDialogDefaults.shape, color = AlertDialogDefaults.containerColor) {
            Column(Modifier.padding(24.dp)) {
              title?.let {
                CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                  ProvideTextStyle(MaterialTheme.typography.headlineSmall) { Box(Modifier.padding(bottom = 16.dp)) { it() } }
                }
              }
              text?.let {
                CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                  ProvideTextStyle(MaterialTheme.typography.bodyMedium) { Box(Modifier.padding(bottom = 24.dp)) { it() } }
                }
              }
              CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
                ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                  // Wrapped buttons keep 12 dp between their rows, as in Material's dialog.
                  FlowRow(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    dismissButton?.invoke()
                    confirmButton()
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}
