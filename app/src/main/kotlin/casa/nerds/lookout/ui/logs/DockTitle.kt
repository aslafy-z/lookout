package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.theme.Mono

/** What a docked log reads, at the start of its one header row: the name on one line, what it is under it. */
@Composable
fun DockTitle(title: String, subtitle: String, modifier: Modifier = Modifier, subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
  Column(modifier.heightIn(min = 48.dp).padding(start = 16.dp, end = 8.dp), verticalArrangement = Arrangement.Center) {
    Text(title, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = subtitleColor, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
  }
}
