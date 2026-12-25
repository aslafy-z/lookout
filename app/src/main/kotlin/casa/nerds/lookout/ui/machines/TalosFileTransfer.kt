package casa.nerds.lookout.ui.machines

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.FileTransfers
import casa.nerds.lookout.talos.FileType
import casa.nerds.lookout.talos.TalosDownload
import casa.nerds.lookout.talos.TalosFiles
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.resolve
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.UnlockException
import casa.nerds.lookout.ui.components.authenticate
import casa.nerds.lookout.ui.components.canUnlock
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A regular file a person may download or share: where it is, its size as listed, what it is
 * taken for, and why it holds [credentials] when its path, a link to it or a first read said so.
 */
data class FileTarget(val path: String, val size: Long, val type: FileType, val credentials: Txt? = null) {
  val name: String
    get() = path.substringAfterLast('/')
}

/** A file on its way: how much of [size] was [received], for a download or to be [shared]. */
data class TransferProgress(val name: String, val received: Long, val size: Long, val shared: Boolean)

/** The one transfer a Files page runs at a time, and what the last one came to. */
@Stable
class FileTransfer internal constructor(private val start: (FileTransfer, FileTarget, Boolean) -> Unit, private val stop: () -> Unit) {
  var running: TransferProgress? by mutableStateOf(null)
    internal set

  /** What the last transfer did, in a few words. */
  var notice: String? by mutableStateOf(null)
    internal set

  /** Why the last transfer did not go through. */
  var failure: String? by mutableStateOf(null)
    internal set

  fun download(target: FileTarget) = start(this, target, false)

  fun share(target: FileTarget) = start(this, target, true)

  fun cancel() = stop()

  /** Takes back what the last transfer came to, for what another action of the page has to say. */
  fun hush() {
    notice = null
    failure = null
  }
}

/**
 * Download and Share for the files of the machine at [node]. A file is read whole through the
 * Talos API into a copy in the cache, a chunk at a time, so its size never weighs on memory;
 * the copy then goes to the place picked in the system's file picker, or to the share sheet
 * through the FileProvider. The picker is asked for a document of no particular type, so it
 * keeps the name of the file as it is. [FileSteps] keeps the order, the device unlocks among
 * it. The copy is deleted once downloaded, when the transfer fails or is cancelled, and, for a
 * share, when the page is left or the next transfer starts. [onStart] is told of each transfer as
 * it starts.
 */
@Composable
fun rememberFileTransfer(data: ClusterData?, node: String?, machine: String, onStart: () -> Unit): FileTransfer {
  val starts by rememberUpdatedState(onStart)
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val picked = remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
  val job = remember { mutableStateOf<Job?>(null) }
  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
      val uri = result.data?.data?.takeIf { result.resultCode == Activity.RESULT_OK }
      val waiting = picked.value
      picked.value = null
      // A document made for a transfer that is no longer there to fill it is removed.
      if (waiting == null || !waiting.complete(uri)) uri?.let { removeDocument(context, it) }
    }
  val sharer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
  val transfer =
    remember(data, node, machine) {
      FileTransfer(
        start = { transfer, target, share ->
          if (job.value?.isActive != true && data != null) {
            starts()
            job.value =
              scope.launch {
                run(context, data, node, machine, target, share, transfer, pick = { name ->
                  val answer = CompletableDeferred<Uri?>()
                  picked.value = answer
                  // The picker is a screen of the app's own: coming back must not lock it.
                  app.lock.ownTrip()
                  picker.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(TalosFiles.BYTES).putExtra(Intent.EXTRA_TITLE, name))
                  answer.await()
                }) { intent ->
                  app.lock.ownTrip()
                  sharer.launch(intent)
                }
              }
          }
        },
        stop = { job.value?.cancel() },
      )
    }
  DisposableEffect(Unit) { onDispose { app.appScope.launch(Dispatchers.IO) { FileTransfers.clear(context.applicationContext) } } }
  return transfer
}

private suspend fun run(
  context: Context,
  data: ClusterData,
  node: String?,
  machine: String,
  target: FileTarget,
  share: Boolean,
  state: FileTransfer,
  pick: suspend (String) -> Uri?,
  send: (Intent) -> Unit,
) {
  state.hush()
  val doors = PhoneDoors(context, data, node, machine, target, if (share) FileUse.SHARE else FileUse.DOWNLOAD, pick, send)
  val steps = FileSteps(doors) { received, size -> state.running = TransferProgress(target.name, received, size, share) }
  try {
    if (steps.run(target, share) && !share) state.notice = context.getString(R.string.files_downloaded)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    // A cancelled call fails in its own words first: the cancellation is what happened.
    currentCoroutineContext().ensureActive()
    state.failure = data.failure(e).told(if (share) R.string.files_not_shared else R.string.files_not_downloaded).resolve(context.resources)
  } finally {
    state.running = null
  }
}

/** The machine at [node] and this phone, for [target] on its way to its [use]. */
private class PhoneDoors(
  private val context: Context,
  private val data: ClusterData,
  private val node: String?,
  private val machine: String,
  private val target: FileTarget,
  private val use: FileUse,
  private val picker: suspend (String) -> Uri?,
  private val sharer: (Intent) -> Unit,
) : FileDoors<Uri> {
  // A text found to hold credentials asks from the thread that receives it.
  override suspend fun unlock(size: Long, credentials: Boolean) = withContext(Dispatchers.Main) { unlockFile(context, machine, target.name, size, use, credentials) }

  override suspend fun pick(): Uri? = picker(target.name)

  override suspend fun open(): TalosDownload = data.talosDownload(node, target.path)

  override suspend fun place(size: Long): File =
    withContext(Dispatchers.IO) {
      val place = FileTransfers.place(context, target.name)
      if ((place.parentFile?.usableSpace ?: Long.MAX_VALUE) < size + SPARE) throw TxtException(txt(R.string.files_no_room))
      place
    }

  override suspend fun save(copy: File, to: Uri) {
    withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(to, "wt")!!.use { out -> copy.inputStream().use { it.copyTo(out, BUFFER) } } }
  }

  override fun send(copy: File, mime: String) = sharer(shareIntent(context, copy, mime))

  override suspend fun discard(to: Uri) = removeDocument(context, to)
}

/** What a file is unlocked for. */
enum class FileUse {
  SHOW,
  DOWNLOAD,
  SHARE,
}

/**
 * The device unlock before a file is used, asked each time: for one that holds [credentials],
 * with a prompt that says so, before it is shown, downloaded or shared; for bytes Lookout
 * cannot judge, before they leave the phone. A phone without a screen lock gets neither.
 */
suspend fun unlockFile(context: Context, machine: String, name: String, size: Long, use: FileUse, credentials: Boolean) {
  if (!canUnlock(context)) throw UnlockException(txt(if (credentials) R.string.files_credentials_no_screen_lock else R.string.files_unlock_no_screen_lock))
  val title =
    context.getString(
      when (use) {
        FileUse.SHOW -> R.string.files_unlock_credentials_show
        FileUse.DOWNLOAD -> if (credentials) R.string.files_unlock_credentials_download else R.string.files_unlock_download
        FileUse.SHARE -> if (credentials) R.string.files_unlock_credentials_share else R.string.files_unlock_share
      }
    )
  if (!authenticate(context, title, "$name · ${fileSize(size)} · $machine")) throw UnlockException(txt(R.string.files_unlock_not_confirmed))
}

/** Removes the document the picker made at [uri], which a transfer that did not finish leaves empty or cut. */
private fun removeDocument(context: Context, uri: Uri) {
  val _ = runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
}

/** The share sheet for [file]: the app picked there may read it, and no other. */
private fun shareIntent(context: Context, file: File, mime: String): Intent {
  val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
  val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  // The clip carries the grant through the chooser to the app picked.
  send.clipData = ClipData.newRawUri(file.name, uri)
  return Intent.createChooser(send, null)
}

/** Room left on the phone beyond the file itself. */
private const val SPARE = 16L * 1024 * 1024
