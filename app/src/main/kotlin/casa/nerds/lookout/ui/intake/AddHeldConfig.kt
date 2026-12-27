package casa.nerds.lookout.ui.intake

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.intake.Incoming
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.components.LocalImportSpan
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.saidOf

/** Offers the kubeconfig [text] that a Secret keeps under [key] to the import sheet, over the pane that shows it. */
@Composable
fun AddHeldConfig(key: String, text: String) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val asked = LocalImportSpan.current
  val span = LocalPane.current.span
  val word = stringResource(R.string.object_add_config)
  TextButton(
    onClick = {
      asked?.value = span
      app.intake.pending.value = Incoming.ofText(text)
    },
    modifier = Modifier.saidOf(word, key),
  ) {
    Text(word)
  }
}
