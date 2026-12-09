package casa.nerds.lookout.ui.logs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.OwnerLink
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Mono

/**
 * What a docked log reads, at the start of its one header row: the name on one line, what it is
 * under it. What the log belongs to ([links]) opens from a menu on a tap of the name, so the
 * lines of the log keep the height; a chevron after the name says the menu is there.
 */
@Composable
fun DockTitle(title: String, subtitle: String, modifier: Modifier = Modifier, links: List<OwnerLink> = emptyList(), navigate: (NavKey) -> Unit = {}, subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
  var open by remember { mutableStateOf(false) }
  Box(modifier) {
    val tap = if (links.isEmpty()) Modifier else Modifier.clickable(onClickLabel = stringResource(R.string.dock_belongs)) { open = true }
    Column(tap.heightIn(min = 48.dp).padding(start = 16.dp, end = 8.dp), verticalArrangement = Arrangement.Center) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
        if (links.isNotEmpty()) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp).rotate(90f))
      }
      if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = subtitleColor, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      links.forEach { link ->
        DropdownMenuItem(
          text = { Text(link.label.text(), maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
          onClick = {
            open = false
            navigate(link.target)
          },
        )
      }
    }
  }
}
