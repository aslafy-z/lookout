package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.Corners

/**
 * The banner at the top of a page that says who owns the object ([text]). With [onClick] the
 * whole banner opens the owner, a chevron at its end. It is then one node for a screen reader and
 * for UI tests, a button named [open] ("Open Argo CD app media") that holds [text].
 */
@Composable
internal fun OwnerBanner(text: String, open: String?, onClick: (() -> Unit)?) {
  val words = @Composable { modifier: Modifier -> Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier) }
  if (onClick == null) {
    Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) { words(Modifier.padding(12.dp)) }
    return
  }
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(
      Modifier.ownerLink(text, open, onClick).heightIn(min = 48.dp).padding(start = 12.dp, end = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      words(Modifier.weight(1f).padding(vertical = 12.dp))
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
  }
}

/**
 * A tap target that opens an owner, told as one button: named [open], holding [text]. Its own
 * semantics replace those of what it draws, so the name and the tap are on one node.
 */
internal fun Modifier.ownerLink(text: String, open: String?, onClick: () -> Unit): Modifier =
  clearAndSetSemantics {
      open?.let { contentDescription = it }
      this.text = AnnotatedString(text)
      role = Role.Button
      onClick {
        onClick()
        true
      }
    }
    .clickable(onClick = onClick)
