package casa.nerds.lookout.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.theme.LookoutTheme

/** A line that asks for care before going on, in the amber of a warning: nothing is broken. */
@Composable
fun Caution(what: Txt) {
  Text(what.text(), style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.healthWarn)
}
