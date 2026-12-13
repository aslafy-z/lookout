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
 * ([sweep]). Where the provider can rename, the document is called `<name>.partial` until the
 * snapshot is whole and checked.
 */
class SnapshotDocument(private val context: Context, private var uri: Uri, private val leftovers: SnapshotLeftovers = leftovers(context)) : SnapshotSink {
  private val resolver = context.contentResolver
  private val base: String = displayName(context, uri) ?: context.getString(R.string.etcd_snapshot_title)
  private var partial = false

  override val name: String
    get() = if (partial) base + PARTIAL else base

  override fun open(): OutputStream {
    keep(uri)
    leftovers.record(uri.toString())
    val renamed = runCatching { DocumentsContract.renameDocument(resolver, uri, base + PARTIAL) }.getOrNull()
    if (renamed != null) {
      keep(renamed)
      leftovers.record(renamed.toString())
      release(uri)
      uri = renamed
      partial = true
    }
    return runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull() ?: throw TxtException(txt(R.string.etcd_snapshot_cannot_write))
  }

  override fun complete(): String {
    // Forgotten first: a death before the rename leaves a whole snapshot under its .partial name, never one removed at the next start.
    leftovers.clear(uri.toString())
    if (partial) {
      runCatching { DocumentsContract.renameDocument(resolver, uri, base) }.getOrNull()?.let { renamed ->
        release(uri)
        uri = renamed
        partial = false
      }
    }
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
    private const val PARTIAL = ".partial"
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
      val recorded = leftovers.recorded() ?: return null
      val uri = Uri.parse(recorded)
      return leftovers.sweep(delete = { DocumentsContract.deleteDocument(context.contentResolver, uri) }, nameOf = { displayName(context, uri) }).also {
        val _ = runCatching { context.contentResolver.releasePersistableUriPermission(uri, GRANT) }
      }
    }
  }
}
