package casa.nerds.lookout.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import casa.nerds.lookout.R
import casa.nerds.lookout.talos.SnapshotSink
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt
import java.io.File
import java.io.OutputStream

/**
 * The document the person picked for an etcd snapshot, written through the system's provider.
 * While it is written its URI is recorded ([SnapshotLeftovers]) and the app keeps its grant
 * across a restart, so a save the process did not see the end of is removed at the next start
 * ([sweep]). It keeps the name it was picked under: a document renamed by its provider comes
 * back under another URI whose grant does not outlive the process, and the next start could
 * then not remove it.
 */
class SnapshotDocument(private val context: Context, private val uri: Uri, private val leftovers: SnapshotLeftovers = leftovers(context)) : SnapshotSink {
  private val resolver = context.contentResolver

  override val name: String = displayName(context, uri) ?: context.getString(R.string.etcd_snapshot_title)

  override fun open(): OutputStream {
    // The record first: a death between the two then leaves a record the next start sweeps, never a grant nothing releases.
    leftovers.record(uri.toString())
    keep(uri)
    return runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull() ?: throw TxtException(txt(R.string.etcd_snapshot_cannot_write))
  }

  override fun complete(): String {
    leftovers.clear(uri.toString())
    release(uri)
    return name
  }

  override fun discard(): Boolean {
    val gone = runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)
    // Forgotten either way: a document that stays is named to the person now.
    leftovers.clear(uri.toString())
    release(uri)
    return gone
  }

  private fun keep(uri: Uri) {
    val _ = runCatching { resolver.takePersistableUriPermission(uri, GRANT) }
  }

  private fun release(uri: Uri) {
    val _ = runCatching { resolver.releasePersistableUriPermission(uri, GRANT) }
  }

  companion object {
    private const val GRANT = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private const val RECORD = "etcd-snapshot-in-flight"

    fun leftovers(context: Context) = SnapshotLeftovers(File(context.noBackupFilesDir, RECORD))

    /** What the provider calls the document at [uri], or null when it does not say. */
    fun displayName(context: Context, uri: Uri): String? =
      runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()

    /**
     * Removes the document a save left when the process died during it, at the start of the
     * next one, and says what came of it once; null when no save was cut short.
     */
    fun sweep(context: Context): Txt? {
      val leftovers = leftovers(context)
      val recorded = leftovers.recorded() ?: return leftovers.told()
      val uri = Uri.parse(recorded)
      return leftovers.sweep(delete = { DocumentsContract.deleteDocument(context.contentResolver, uri) }, nameOf = { displayName(context, uri) }).also {
        val _ = runCatching { context.contentResolver.releasePersistableUriPermission(uri, GRANT) }
      }
    }
  }
}
