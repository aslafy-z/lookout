package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.components.LocalImportSpan
import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.intake.Incoming
import casa.nerds.lookout.intake.ScanRequest
import casa.nerds.lookout.store.PastedConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ways in for kubeconfigs and talosconfigs: a file, text copied to the clipboard, or a QR code. */
class ConfigImports(
  /** A config file, for the cluster of the key given ([Incoming.cluster]). */
  val pick: (String?) -> Unit,
  /** Whatever config the clipboard holds, for the cluster of the key given. */
  val paste: (String?) -> Unit,
  /** Opens the scan of a QR code, for the cluster of the key given. */
  val scan: (String?) -> Unit,
)

/**
 * What is picked, pasted or scanned goes to the import sheet, as what another app shares does:
 * the same check, each context with its own state, stored on Add only. [onResult] gets a
 * sentence when there is nothing to show there: the clipboard holds no config.
 */
@Composable
fun rememberConfigImports(onResult: (String) -> Unit): ConfigImports {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val clipboard = remember { context.getSystemService(ClipboardManager::class.java) }
  // Survives recomposition: the picker's result arrives after the screen recomposed.
  val pickedFor = remember { mutableStateOf<String?>(null) }
  val result by rememberUpdatedState(onResult)
  // The sheet of what is imported opens over the pane that asked.
  val asked = LocalImportSpan.current
  val span by rememberUpdatedState(LocalPane.current.span)

  fun offer(uri: Uri, cluster: String?) =
    scope.launch { app.intake.pending.value = withContext(Dispatchers.IO) { Incoming.ofStream(cluster) { context.contentResolver.openInputStream(uri) } } }

  // A pick, a paste or a scan that brings nothing leaves no span behind: the next config from
  // another app opens in the middle again.
  val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) offer(uri, pickedFor.value) else asked?.value = null }

  return remember {
    ConfigImports(
      // A picker is a screen of the app's own: coming back from it must not lock the app.
      pick = { cluster ->
        asked?.value = span
        pickedFor.value = cluster
        app.lock.ownTrip()
        picker.launch(arrayOf("*/*"))
      },
      paste = { cluster ->
        asked?.value = span
        // Read only on a tap, never on its own: the clipboard may hold anything.
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        scope.launch {
          val incoming = withContext(Dispatchers.Default) { Incoming.ofText(text, cluster).takeIf { PastedConfig.of(it.text.orEmpty()) != PastedConfig.UNKNOWN } }
          if (incoming == null) {
            asked?.value = null
            result(context.getString(R.string.fleet_paste_unknown))
          } else app.intake.pending.value = incoming
        }
      },
      scan = { cluster ->
        asked?.value = span
        app.intake.scan.value = ScanRequest(cluster)
      },
    )
  }
}
