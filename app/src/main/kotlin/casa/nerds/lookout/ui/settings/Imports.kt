package casa.nerds.lookout.ui.settings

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
import casa.nerds.lookout.intake.ScanRequest
import casa.nerds.lookout.store.PastedConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ways in for kubeconfigs and talosconfigs: a file, text copied to the clipboard, or a QR code. */
class ConfigImports(
  val pickKubeconfig: () -> Unit,
  /** A talosconfig file, paired with the cluster key given (null: the cluster in use). */
  val pickTalosconfig: (String?) -> Unit,
  /** Whatever config the clipboard holds; a talosconfig is paired like [pickTalosconfig]. */
  val paste: (String?) -> Unit,
  /** Opens the scan of a QR code; what it reads is shown before it is stored, and a talosconfig is paired like [pickTalosconfig]. */
  val scan: (String?) -> Unit,
)

/** [onResult] gets a sentence saying what was imported or why it failed. */
@Composable
fun rememberConfigImports(onResult: (String) -> Unit): ConfigImports {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val clipboard = remember { context.getSystemService(ClipboardManager::class.java) }
  // Survives recomposition: the picker's result arrives after the screen recomposed.
  val talosFor = remember { mutableStateOf<String?>(null) }
  val result by rememberUpdatedState(onResult)

  fun report(block: suspend () -> String) =
    scope.launch { result(try { block() } catch (e: Exception) { context.getString(R.string.fleet_import_failed, e.message ?: e::class.simpleName) }) }

  suspend fun read(uri: Uri) = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }

  suspend fun importKube(text: String) = app.importKubeconfig(text).let { context.resources.getQuantityString(R.plurals.fleet_imported, it.size, it.size) }

  suspend fun importTalos(text: String, cluster: String?) =
    app.talos.import(text, cluster ?: app.clusters.selected.value?.key).let { context.resources.getQuantityString(R.plurals.fleet_talos_imported, it.size, it.size) }

  val kubePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) report { importKube(read(uri)) } }
  val talosPicker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      val cluster = talosFor.value
      if (uri != null) report { importTalos(read(uri), cluster) }
    }

  return remember {
    ConfigImports(
      // A picker is a screen of the app's own: coming back from it must not lock the app.
      pickKubeconfig = {
        app.lock.ownTrip()
        kubePicker.launch(arrayOf("*/*"))
      },
      pickTalosconfig = { cluster ->
        talosFor.value = cluster
        app.lock.ownTrip()
        talosPicker.launch(arrayOf("*/*"))
      },
      paste = { cluster ->
        // Read only on a tap, never on its own: the clipboard may hold anything.
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        report {
          when (PastedConfig.of(text)) {
            PastedConfig.KUBECONFIG -> importKube(text)
            PastedConfig.TALOSCONFIG -> importTalos(text, cluster)
            PastedConfig.UNKNOWN -> context.getString(R.string.fleet_paste_unknown)
          }
        }
      },
      scan = { cluster -> app.intake.scan.value = ScanRequest(cluster) },
    )
  }
}
