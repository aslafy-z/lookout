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
 * The banner at the top of a page that says who owns the object ([text]), a note (a fact, gray,
 * the managed icon), never a warning: the sheets of the changes it undoes caution. With [onClick] the
 * whole banner opens the owner, a chevron at its end. It is then one node for a screen reader and
 * for UI tests, a button named [open] ("Open Argo CD app media") that holds [text].
 */
@Composable
internal fun OwnerBanner(text: String, open: String?, onClick: (() -> Unit)?) {
  // A note of the Notice system: the managed icon in gray, the words in the second text color.
  val icon = @Composable { Icon(painterResource(R.drawable.ic_notice_managed), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp)) }
  val words = @Composable { modifier: Modifier -> Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier) }
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(
      (if (onClick != null) Modifier.ownerLink(text, open, onClick).heightIn(min = 48.dp) else Modifier).padding(start = 12.dp, end = if (onClick != null) 8.dp else 12.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      icon()
      words(Modifier.weight(1f).padding(vertical = 12.dp))
      if (onClick != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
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
