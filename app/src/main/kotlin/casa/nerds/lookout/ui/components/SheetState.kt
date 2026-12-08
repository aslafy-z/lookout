package casa.nerds.lookout.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable

/**
 * The state of a modal sheet: it opens fully expanded, with no half-open stop. [confirmValueChange]
 * can keep it open, as a sheet does while its write is on the way.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberSheetState(confirmValueChange: (SheetValue) -> Boolean = { true }): SheetState =
  rememberBottomSheetState(
    initialValue = SheetValue.Hidden,
    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    confirmValueChange = confirmValueChange,
  )
