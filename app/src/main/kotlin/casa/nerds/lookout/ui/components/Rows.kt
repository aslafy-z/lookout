package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.theme.Corners

/** The line between two rows of a flat list. */
@Composable
fun Hairline(modifier: Modifier = Modifier) {
  HorizontalDivider(modifier, color = MaterialTheme.colorScheme.outlineVariant)
}

/**
 * A list as one flat surface: each of [items] is a [row] on the page itself, a hairline between
 * two of them, and no card around any.
 */
@Composable
fun <T> FlatRows(items: List<T>, modifier: Modifier = Modifier, row: @Composable (T) -> Unit) {
  Column(modifier) {
    items.forEachIndexed { i, item ->
      if (i > 0) Hairline()
      row(item)
    }
  }
}

/**
 * A row of a list that opens what it names, as Search lists objects: flat on the page, at least
 * 48 dp high, a pressed shape when tapped. [leading] is a kind or a health glyph, [content] the
 * name and the line under it, [trailing] what acts on the row alone (a copy menu, Show).
 */
@Composable
fun ListRow(onClick: () -> Unit, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, trailing: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
  Surface(onClick = onClick, shape = Corners.card, color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxWidth().heightIn(min = 48.dp)) {
    Row(Modifier.padding(start = 8.dp, end = if (trailing != null) 0.dp else 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      leading?.invoke()
      Column(Modifier.weight(1f), content = content)
      trailing?.invoke(this)
    }
  }
}
