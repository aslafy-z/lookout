package casa.nerds.lookout.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import casa.nerds.lookout.R

/** Copies [text] (read when tapped) to the clipboard; Android shows that it was copied. */
@Composable
fun CopyButton(label: String, modifier: Modifier = Modifier, text: () -> String) {
  val context = LocalContext.current
  IconButton(
    onClick = { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text())) },
    modifier = modifier,
  ) {
    Icon(painterResource(R.drawable.ic_copy), contentDescription = stringResource(R.string.copy_what, label))
  }
}
