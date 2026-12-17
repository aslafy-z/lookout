package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.windowName

/**
 * Design study only: which way a log chooses its run and its window, from the extra
 * `design_log_range` (0 today, 1 the clock alone, 2 the clock picks the run and the chips the
 * window, 3 one chip at the top for both).
 */
object LogRangeDesign {
  var option: String = "0"

  /** The chips of a history's windows over the log. */
  val chips: Boolean
    get() = option == "0" || option == "2"

  /** The clock in the bar, or in the options menu. */
  val clock: Boolean
    get() = option != "3"

  /** The clock's menu lists the windows; without them it has one choice, the history. */
  val windowsInClock: Boolean
    get() = option == "0" || option == "1"

  /** One chip over the log holds the clock's whole menu. */
  val topChip: Boolean
    get() = option == "3"
}

/** Option 3: the run or window shown, in a chip over the log that opens the clock's menu. */
@Composable
fun RunChip(time: LogTime, modifier: Modifier = Modifier) {
  var open by remember { mutableStateOf(false) }
  val label =
    when (time.now) {
      LogRun.LIVE -> stringResource(R.string.logs_live)
      LogRun.PREVIOUS -> stringResource(R.string.logs_previous)
      LogRun.HISTORY -> windowName(time.window)
    }
  Box(modifier) {
    FilterChip(
      selected = time.notLive,
      onClick = { open = true },
      modifier = Modifier.semantics { role = Role.DropdownList },
      label = { Text(label, maxLines = 1) },
      leadingIcon = { Icon(painterResource(R.drawable.ic_history), contentDescription = null, modifier = Modifier.size(20.dp)) },
      trailingIcon = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, modifier = Modifier.size(20.dp).rotate(90f)) },
    )
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) { TimeItems(time) { open = false } }
  }
}
