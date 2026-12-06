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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R

/**
 * A "Details" row that unfolds [lines] under it, folded until it is tapped. A sheet says what
 * its action does in one line and keeps the rest here, so its button stays in reach.
 */
@Composable
fun Details(lines: List<String>, modifier: Modifier = Modifier) {
  if (lines.isEmpty()) return
  Details(modifier) { lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
}

/** A "Details" row that unfolds [content] under it, folded until it is tapped. */
@Composable
fun Details(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  var open by rememberSaveable { mutableStateOf(false) }
  Column(modifier.fillMaxWidth()) {
    Row(
      Modifier.fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .clickable(onClickLabel = stringResource(if (open) R.string.details_fold else R.string.details_unfold)) { open = !open }
        .heightIn(min = 48.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 6.dp).size(18.dp).rotate(if (open) 90f else 0f))
      Text(stringResource(R.string.details), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (open) {
      Column(Modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
  }
}
