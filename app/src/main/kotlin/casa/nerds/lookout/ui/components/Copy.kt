package casa.nerds.lookout.ui.components

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
  IconButton(
    onClick = {
      val clip = ClipData.newPlainText(label, text())
      if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
      context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    },
    modifier = modifier,
  ) {
    Icon(painterResource(R.drawable.ic_copy), contentDescription = stringResource(R.string.copy_what, label))
  }
}
