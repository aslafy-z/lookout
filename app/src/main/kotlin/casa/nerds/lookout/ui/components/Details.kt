package casa.nerds.lookout.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.Corners

/**
 * A "Details" row that unfolds [lines] under it, folded until it is tapped. A sheet says what
 * its action does in one line and keeps the rest here, so its button stays in reach.
 */
@Composable
fun Details(lines: List<String>, modifier: Modifier = Modifier) {
  if (lines.isEmpty()) return
  Details(modifier) { lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
}

/** A "Details" row, or one named [title], that unfolds [content] under it, folded until it is tapped. */
@Composable
fun Details(modifier: Modifier = Modifier, title: String = stringResource(R.string.details), content: @Composable ColumnScope.() -> Unit) {
  var open by rememberSaveable { mutableStateOf(false) }
  Column(modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth()
        .clip(Corners.inset)
        .clickable(onClickLabel = stringResource(if (open) R.string.details_fold else R.string.details_unfold)) { open = !open }
        .heightIn(min = 48.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FoldChevron(open, Modifier.padding(end = 8.dp), describe = false)
      Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) {
      Column(Modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
  }
}

/**
 * The chevron of what unfolds in place: pointing down, up once open, so it is not taken for the
 * chevron pointing right of a row that opens a page. [describe] names it for a screen reader
 * where the row it ends has no label of its own; [tint] is the second text color of what it
 * sits on (a notice's container).
 */
@Composable
fun FoldChevron(open: Boolean, modifier: Modifier = Modifier, describe: Boolean = true, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
  Icon(
    painterResource(R.drawable.ic_chevron),
    contentDescription = if (describe) stringResource(if (open) R.string.details_fold else R.string.details_unfold) else null,
    tint = tint,
    modifier = modifier.size(20.dp).rotate(if (open) 270f else 90f),
  )
}
