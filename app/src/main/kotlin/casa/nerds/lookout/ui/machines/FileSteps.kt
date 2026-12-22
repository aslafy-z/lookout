package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.R
import casa.nerds.lookout.talos.FileKind
import casa.nerds.lookout.talos.TalosDownload
import casa.nerds.lookout.talos.TalosFileGate
import casa.nerds.lookout.talos.TalosFiles
import casa.nerds.lookout.talos.TalosTransfer
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** What a transfer needs of the phone and of the machine, for one file that goes to a document [D] or to the share sheet. */
internal interface FileDoors<D : Any> {
  /** The device unlock for a file of [size] bytes; throws when it is not given. */
  suspend fun unlock(size: Long, credentials: Boolean)

  /** Where the person wants the file, null when they gave up. */
  suspend fun pick(): D?

  /** Finds the file on the machine; its bytes come once collected. */
  suspend fun open(): TalosDownload

  /** An empty place on the phone for a copy of [size] bytes; throws when there is no room for it. */
  suspend fun place(size: Long): File

  suspend fun save(copy: File, to: D)

  fun send(copy: File, mime: String)

  /** Removes the document at [to], which a transfer that did not finish leaves empty or cut. */
  suspend fun discard(to: D)
}

/**
 * The order in which a file of a machine leaves the phone. One that holds credentials takes the
 * unlock that says so once: before anything else when its path or an earlier read told, before
 * its bytes when a link led to some, and on the way, the call held open, when its text shows
 * some. Bytes nobody can judge take the other unlock, first when the name says so, once they
 * are received when only they did. The file is saved or sent after all of these, and a transfer
 * that ends before that leaves neither its copy nor its document behind.
 */
internal class FileSteps<D : Any>(private val doors: FileDoors<D>, private val progress: (received: Long, size: Long) -> Unit = { _, _ -> }) {
  /** Whether [target] was sent, for a [share], or saved: false when no place was picked for it. */
  suspend fun run(target: FileTarget, share: Boolean): Boolean {
    var destination: D? = null
    var copy: File? = null
    var left = false
    try {
      val rule = TalosFileGate.actions(target.path, target.type.kind)
      if (!rule.export) throw TxtException(TalosFileGate.refusal(target.path) ?: txt(R.string.files_not_a_file))
      // Which unlock was given: the one for credentials covers the whole file, the other only bytes nobody can judge.
      var forCredentials = rule.credentials != null || target.credentials != null
      val asked = forCredentials || rule.unlock
      if (asked) doors.unlock(target.size, credentials = forCredentials)
      if (!share) destination = doors.pick() ?: return false
      val download = doors.open()
      // A link the listing did not show may lead to credentials: known only now.
      if (download.credentials != null && !forCredentials) {
        doors.unlock(download.size, credentials = true)
        forCredentials = true
      }
      val place = doors.place(download.size)
      copy = place
      progress(0, download.size)
      var shown = 0L
      val received =
        withContext(Dispatchers.IO) {
          place.outputStream().buffered(BUFFER).use { out ->
            TalosTransfer.receive(
              download.chunks,
              out,
              scan = !forCredentials,
              progress = { bytes ->
                if (bytes - shown >= STEP) {
                  shown = bytes
                  progress(bytes, download.size)
                }
              },
              // The read waits, open, while the prompt shows: nothing is asked of the machine twice.
              confirm = { doors.unlock(download.size, credentials = true) },
            )
          }
        }
      progress(received.bytes, maxOf(download.size, received.bytes))
      if (TalosFileGate.unlockAfter(received, asked = asked || forCredentials)) doors.unlock(received.bytes, credentials = false)
      val to = destination
      if (to != null) {
        doors.save(place, to)
      } else {
        // A name that promised text over bytes that are none is shared as bytes.
        doors.send(place, if (!received.text && target.type.kind == FileKind.TEXT) TalosFiles.BYTES else target.type.mime)
      }
      left = true
      return true
    } finally {
      // The app picked in the share sheet reads the copy after this.
      val leftover = copy.takeIf { !left || !share }
      val unfinished = destination.takeIf { !left }
      if (leftover != null || unfinished != null) {
        withContext(NonCancellable + Dispatchers.IO) {
          leftover?.delete()
          unfinished?.let { doors.discard(it) }
        }
      }
    }
  }

  private companion object {
    /** How far a transfer goes between two updates of its progress. */
    const val STEP = 256L * 1024
  }
}

/** The bytes of a file held at once on their way to a copy or out of it. */
internal const val BUFFER = 64 * 1024
