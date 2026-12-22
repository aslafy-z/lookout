package casa.nerds.lookout.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics

/** The title of a sheet, a heading for a screen reader: what a jump by headings lands on first. */
@Composable
fun SheetTitle(title: String, modifier: Modifier = Modifier) {
  Text(title, style = MaterialTheme.typography.headlineSmall, modifier = modifier.semantics { heading() })
}
