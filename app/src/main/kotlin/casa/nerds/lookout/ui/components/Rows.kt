package casa.nerds.lookout.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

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
