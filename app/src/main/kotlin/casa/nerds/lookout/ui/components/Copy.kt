package casa.nerds.lookout.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import casa.nerds.lookout.R

/**
 * Copies [text] (read when tapped) to the clipboard; Android shows that it was copied. A
 * [sensitive] copy (a Secret value) is flagged so Android does not preview its content.
 */
@Composable
fun CopyButton(label: String, modifier: Modifier = Modifier, sensitive: Boolean = false, text: () -> String) {
  val context = LocalContext.current
  val flagged = LocalSensitiveCopies.current
  IconButton(
    onClick = { copyToClipboard(context, label, text(), sensitive || flagged) },
    modifier = modifier,
  ) {
    Icon(painterResource(R.drawable.ic_copy), contentDescription = stringResource(R.string.copy_what, label))
  }
}

/** Puts [text] on the clipboard; a [sensitive] copy (a Secret value) is not previewed by Android. */
fun copyToClipboard(context: android.content.Context, label: String, text: String, sensitive: Boolean = false) {
  val clip = ClipData.newPlainText(label, text)
  if (sensitive) flagSensitive(clip)
  context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

private fun flagSensitive(clip: ClipData) {
  clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
}

private val LocalSensitiveCopies = staticCompositionLocalOf { false }

/**
 * Flags every copy made in [content] as sensitive, by a copy button or a menu and by a text
 * selection, so Android previews none of it: for what shows only after the device unlock.
 */
@Composable
fun SensitiveCopies(content: @Composable () -> Unit) {
  val clipboard = LocalClipboard.current
  val flagging =
    remember(clipboard) {
      object : Clipboard by clipboard {
        override suspend fun setClipEntry(clipEntry: ClipEntry?) = clipboard.setClipEntry(clipEntry?.also { flagSensitive(it.clipData) })
      }
    }
  CompositionLocalProvider(LocalSensitiveCopies provides true, LocalClipboard provides flagging, content = content)
}

/** A copy button offering several copies of one thing (value, key, key=value). */
@Composable
fun CopyMenu(label: String, choices: List<Pair<String, () -> String>>, sensitive: Boolean = false) {
  val context = LocalContext.current
  val flagged = LocalSensitiveCopies.current
  var open by remember { mutableStateOf(false) }
  Box {
    IconButton(onClick = { open = true }) { Icon(painterResource(R.drawable.ic_copy), contentDescription = stringResource(R.string.copy_what, label)) }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      choices.forEach { (name, text) ->
        DropdownMenuItem(
          text = { Text(name) },
          onClick = {
            open = false
            copyToClipboard(context, label, text(), sensitive || flagged)
          },
        )
      }
    }
  }
}

