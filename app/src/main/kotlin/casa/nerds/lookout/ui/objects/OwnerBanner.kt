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
import androidx.compose.ui.platform.LocalDensity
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
  // A note of the Notice system, at its sizes: the managed icon in gray on the first line, the words in the second text color.
  val firstLine = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(
      (if (onClick != null) Modifier.ownerLink(text, open, onClick) else Modifier).heightIn(min = if (onClick != null) 48.dp else 36.dp).padding(horizontal = 12.dp, vertical = 8.dp),
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        painterResource(R.drawable.ic_notice_managed),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = ((firstLine - 16.dp) / 2).coerceAtLeast(0.dp)).size(16.dp),
      )
      Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
      if (onClick != null) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterVertically).size(16.dp))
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
