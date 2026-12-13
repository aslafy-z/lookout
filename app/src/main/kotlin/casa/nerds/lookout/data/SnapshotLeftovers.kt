package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.io.File

/**
 * The document an etcd snapshot is being written to, recorded by its URI alone while the save
 * runs, in the app's no-backup storage ([file]). A save clears it once it ends, whole or not; a
 * process that died mid-save (swiped away, killed in the background) leaves it, and the next
 * start removes that partial snapshot ([sweep]): it holds every Secret of the cluster.
 */
class SnapshotLeftovers(private val file: File) {
  /** Records [uri] as the document being written, in place of any other. */
  fun record(uri: String) {
    file.parentFile?.mkdirs()
    // Written whole then moved, so a death mid-write leaves the last record, not half of one.
    val next = File(file.path + ".next")
    next.writeText(uri)
    if (!next.renameTo(file)) {
      file.writeText(uri)
      next.delete()
    }
  }

  /** The document a save was writing when it was recorded, or null. */
  fun recorded(): String? = file.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

  /** Forgets [uri] once its save ended; a record of another document stays. */
  fun clear(uri: String) {
    if (recorded() == uri) file.delete()
  }

  /**
   * Removes the document a dead save left, with [delete] (true when it is gone), and forgets it
   * whatever came of it, so the person is told once: what was removed, named by [nameOf] when
   * the provider still says, or what to delete and where. Null when no save was cut short.
   */
  fun sweep(delete: (String) -> Boolean, nameOf: (String) -> String?): Txt? {
    val uri = recorded() ?: return null
    val name = runCatching { nameOf(uri) }.getOrNull()
    val removed = runCatching { delete(uri) }.getOrDefault(false)
    file.delete()
    return when {
      removed && name != null -> txt(R.string.etcd_snapshot_leftover_removed, name)
      removed -> txt(R.string.etcd_snapshot_leftover_removed_unnamed)
      name != null -> txt(R.string.etcd_snapshot_leftover_stays, name)
      else -> txt(R.string.etcd_snapshot_leftover_lost)
    }
  }
}
