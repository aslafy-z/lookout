package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.NoteCard

/**
 * The banner at the top of a page that says who owns the object ([text]), a note (a fact, gray,
 * the managed icon), never a warning: the sheets of the changes it undoes caution. With [onClick] the
 * whole banner opens the owner, a chevron at its end. It is then one node for a screen reader and
 * for UI tests, a button named [open] ("Open Argo CD app media") that holds [text].
 */
@Composable
internal fun OwnerBanner(text: String, open: String?, onClick: (() -> Unit)?) {
  // A note of the Notice system: the managed icon in gray, the words in the second text color.
  NoteCard(AnnotatedString(text), onClick?.let { Modifier.ownerLink(text, open, it) }) {
    Icon(painterResource(R.drawable.ic_notice_managed), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = it)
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
