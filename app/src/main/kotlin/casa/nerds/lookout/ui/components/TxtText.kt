package casa.nerds.lookout.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.resolve

/** [this] in the language of the app, read again when the configuration changes. */
@Composable
@ReadOnlyComposable
fun Txt.text(): String {
  LocalConfiguration.current
  return resolve(LocalContext.current.resources)
}
