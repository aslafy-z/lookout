package casa.nerds.lookout.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.ui.theme.Mono

/**
 * Copies [text] (read when tapped) to the clipboard. [what] names what it copies, in a few words
 * ("image name", "revision"): the button is read as "Copy image name" and the copy is confirmed
 * as "Copied image name". A [sensitive] copy (a Secret value) is flagged so Android does not
 * preview its content.
 */
@Composable
fun CopyButton(what: String, modifier: Modifier = Modifier, sensitive: Boolean = false, text: () -> String) {
  val context = LocalContext.current
  val flagged = LocalSensitiveCopies.current
  IconButton(
    onClick = { copyToClipboard(context, what, text(), sensitive || flagged) },
    modifier = modifier,
  ) {
    Icon(painterResource(R.drawable.ic_copy), contentDescription = stringResource(R.string.copy_what, what))
  }
}

/**
 * Puts [text] on the clipboard and says "Copied [what]" in a toast where Android does not: before
 * Android 13, or for a [form] picked in a menu, which Android's own notice cannot name. A
 * [sensitive] copy (a Secret value) is not previewed by Android. A text the clipboard cannot
 * take is not copied, and [tooLong] says so: a toast, unless the screen has a better way.
 */
fun copyToClipboard(
  context: Context,
  what: String,
  text: String,
  sensitive: Boolean = false,
  form: Boolean = false,
  tooLong: () -> Unit = { Toast.makeText(context, context.getString(R.string.copy_too_long, what), Toast.LENGTH_LONG).show() },
) {
  if (!ClipLimit.fits(text)) return tooLong()
  val clip = ClipData.newPlainText(what, text)
  if (sensitive) flagSensitive(clip)
  context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
  // From Android 13 the system confirms a copy itself; it cannot say which [form] of a value was
  // picked in a menu, so only that copy is said again ("Copied image name").
  if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || form) Toast.makeText(context, context.getString(R.string.copied_what, what), Toast.LENGTH_SHORT).show()
}

/**
 * What the clipboard can take. A copy crosses to the system in one Binder transaction, whose
 * buffer of 1 MB the whole app shares: a larger one ends the app.
 */
object ClipLimit {
  /** Half of that buffer, at two bytes a character. */
  const val CHARACTERS = 250_000

  fun fits(text: String): Boolean = text.length <= CHARACTERS
}

private fun flagSensitive(clip: ClipData) {
  clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
}

private val LocalSensitiveCopies = staticCompositionLocalOf { false }

/**
 * Flags every copy made in [content] as sensitive, by a copy button or a menu and by a text
 * selection, so Android previews none of it: for what shows only after the device unlock, and
 * the values of a Secret. Without [on] the content is as it is.
 */
@Composable
fun SensitiveCopies(on: Boolean = true, content: @Composable () -> Unit) {
  val clipboard = LocalClipboard.current
  val flagging =
    remember(clipboard) {
      object : Clipboard by clipboard {
        override suspend fun setClipEntry(clipEntry: ClipEntry?) = clipboard.setClipEntry(clipEntry?.also { flagSensitive(it.clipData) })
      }
    }
  // One call of the content for both: it keeps its state, a text being typed, when [on] changes.
  CompositionLocalProvider(LocalSensitiveCopies provides (on || LocalSensitiveCopies.current), LocalClipboard provides if (on) flagging else clipboard, content = content)
}

/**
 * A copy button offering several forms of one thing, [label] (a key, "image"), each named by what
 * it copies: an item reads "Copy key=value" and its copy is confirmed as "Copied key=value".
 * With [preview], each item shows under its name the text it copies, on one line: for forms that
 * differ by a few characters (an image with its tag or its digest).
 */
@Composable
fun CopyMenu(label: String, choices: List<Pair<String, () -> String>>, sensitive: Boolean = false, preview: Boolean = false) {
  val context = LocalContext.current
  val flagged = LocalSensitiveCopies.current
  var open by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { open = true }) { Icon(painterResource(R.drawable.ic_copy), contentDescription = stringResource(R.string.copy_what, label)) }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      choices.forEach { (what, text) ->
        DropdownMenuItem(
          text = {
            Column {
              Text(stringResource(R.string.copy_what, what))
              if (preview) Text(text(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
            }
          },
          onClick = {
            open = false
            copyToClipboard(context, what, text(), sensitive || flagged, form = choices.size > 1)
          },
        )
      }
    }
  }
}

/** [copies] in a [CopyMenu]. */
@Composable
@JvmName("CopyMenuOf")
fun CopyMenu(label: String, copies: List<PageCopy>, sensitive: Boolean = false, preview: Boolean = false) =
  CopyMenu(label, copies.map { c -> c.what.text() to { c.text } }, sensitive, preview)
