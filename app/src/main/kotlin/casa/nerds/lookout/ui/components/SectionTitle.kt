package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/**
 * The title of a section of a page, the same on every page: in the first text color, so the
 * sections of a page read before their rows, with room above it that sets the section apart. [mono] is for a title
 * that is data (a namespace, a zone). [trailing] holds what acts on the whole section (Copy,
 * See all), at the end of the line.
 */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, mono: FontFamily? = null, trailing: (@Composable RowScope.() -> Unit)? = null) {
  Row(modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = if (trailing != null) 40.dp else 28.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(title, style = MaterialTheme.typography.titleSmall, fontFamily = mono, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f).semantics { heading() })
    trailing?.invoke(this)
  }
}
