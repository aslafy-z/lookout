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
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.FileTransfers
import casa.nerds.lookout.talos.FileKind
import casa.nerds.lookout.talos.FileType
import casa.nerds.lookout.talos.TalosFiles
import casa.nerds.lookout.talos.TalosFileGate
import casa.nerds.lookout.talos.TalosTransfer
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.UnlockException
import casa.nerds.lookout.ui.components.authenticate
import casa.nerds.lookout.ui.components.canUnlock
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A regular file a person may download or share: where it is, its size as listed, and what it is taken for. */
data class FileTarget(val path: String, val size: Long, val type: FileType) {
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
}

/**
 * Download and Share for the files of the machine at [node]. A file is read whole through the
 * Talos API into a copy in the cache, a chunk at a time, so its size never weighs on memory;
 * the copy then goes to the place picked in the system's file picker, or to the share sheet
 * through the FileProvider. The picker is asked for a document of no particular type, so it
 * keeps the name of the file as it is. A text is judged whole on the way and refused when it holds what
 * the gate refuses. Bytes cannot be judged: they leave only once the device unlock confirmed
 * it, asked before the transfer when the name says so and after it when the bytes did. The copy
 * is deleted once downloaded, when the transfer fails or is cancelled, and, for a share, when
 * the page is left or the next transfer starts.
 */
@Composable
fun rememberFileTransfer(data: ClusterData?, node: String?, machine: String): FileTransfer {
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
      if (waiting == null || !waiting.complete(uri)) uri?.let { discard(context, it) }
    }
  val sharer = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
  val transfer =
    remember(data, node, machine) {
      FileTransfer(
        start = { transfer, target, share ->
          if (job.value?.isActive != true && data != null) {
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
  state.notice = null
  state.failure = null
  var destination: Uri? = null
  var copy: File? = null
  var kept = false
  var done = false
  try {
    val rule = TalosFileGate.actions(target.path, target.type.kind)
    if (!rule.export) throw TxtException(TalosFileGate.refusal(target.path) ?: txt(R.string.files_not_a_file))
    if (rule.unlock) unlock(context, machine, target, share)
    if (!share) destination = pick(target.name) ?: return
    val download = data.talosDownload(node, target.path)
    val place = withContext(Dispatchers.IO) { FileTransfers.place(context, target.name) }
    copy = place
    if (withContext(Dispatchers.IO) { place.parentFile?.usableSpace ?: Long.MAX_VALUE } < download.size + SPARE) throw TxtException(txt(R.string.files_no_room))
    state.running = TransferProgress(target.name, 0, download.size, share)
    var shown = 0L
    val received =
      withContext(Dispatchers.IO) {
        place.outputStream().buffered(BUFFER).use { out ->
          TalosTransfer.receive(download.chunks, out) { bytes ->
            if (bytes - shown >= STEP) {
              shown = bytes
              state.running = TransferProgress(target.name, bytes, download.size, share)
            }
          }
        }
      }
    state.running = TransferProgress(target.name, received.bytes, maxOf(download.size, received.bytes), share)
    received.refusal?.let { throw TxtException(it) }
    if (TalosFileGate.unlockAfter(received, asked = rule.unlock)) unlock(context, machine, target, share)
    if (share) {
      kept = true
      // A name that promised text over bytes that are none is shared as bytes.
      send(shareIntent(context, place, if (!received.text && target.type.kind == FileKind.TEXT) TalosFiles.BYTES else target.type.mime))
    } else {
      val to = destination ?: return
      withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(to, "wt")!!.use { out -> place.inputStream().use { it.copyTo(out, BUFFER) } } }
      done = true
      state.notice = context.getString(R.string.files_downloaded)
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    // A cancelled call fails in its own words first: the cancellation is what happened.
    currentCoroutineContext().ensureActive()
    state.failure = context.getString(if (share) R.string.files_not_shared else R.string.files_not_downloaded, e.message ?: e::class.simpleName)
  } finally {
    state.running = null
    val leftover = copy.takeIf { !kept }
    val unfinished = destination.takeIf { !done }
    if (leftover != null || unfinished != null) {
      withContext(NonCancellable + Dispatchers.IO) {
        leftover?.delete()
        unfinished?.let { discard(context, it) }
      }
    }
  }
}

/** The device unlock before bytes Lookout cannot judge leave the phone; a phone without a screen lock sends none. */
private suspend fun unlock(context: Context, machine: String, target: FileTarget, share: Boolean) {
  if (!canUnlock(context)) throw UnlockException(txt(R.string.files_unlock_no_screen_lock))
  val title = context.getString(if (share) R.string.files_unlock_share else R.string.files_unlock_download)
  if (!authenticate(context, title, "${target.name} · ${fileSize(target.size)} · $machine")) throw UnlockException(txt(R.string.files_unlock_not_confirmed))
}

/** Removes the document the picker made at [uri], which a transfer that did not finish leaves empty or cut. */
private fun discard(context: Context, uri: Uri) {
  runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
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

/** How far a transfer goes between two updates of its progress. */
private const val STEP = 256L * 1024

private const val BUFFER = 64 * 1024
