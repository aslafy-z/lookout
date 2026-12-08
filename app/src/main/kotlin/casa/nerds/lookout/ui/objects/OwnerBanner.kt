package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.Corners

/**
 * The banner at the top of a page that says who owns the object ([text]). With [onClick] the
 * whole banner opens the owner, a chevron at its end, and a screen reader hears [open] ("Open
 * Argo CD app media") before the text; without, it only tells.
 */
@Composable
internal fun OwnerBanner(text: String, open: String?, onClick: (() -> Unit)?) {
  val words = @Composable { modifier: Modifier -> Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier) }
  if (onClick == null) {
    Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) { words(Modifier.padding(12.dp)) }
    return
  }
  Surface(
    onClick = onClick,
    shape = Corners.card,
    color = MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth().semantics { if (open != null) contentDescription = open },
  ) {
    Row(Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      words(Modifier.weight(1f).padding(vertical = 12.dp))
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
  }
}
