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
    val uri = recorded() ?: return told()
    val name = runCatching { nameOf(uri) }.getOrNull()
    val removed = runCatching { delete(uri) }.getOrDefault(false)
    // What to say is kept until it was shown: a start in the background (a widget, the update
    // worker) may sweep and end before Lookout is opened, and a file left in place must be told.
    tell.parentFile?.mkdirs()
    tell.writeText((if (removed) "removed" else "stays") + "\n" + name.orEmpty())
    file.delete()
    return told()
  }

  /** What a sweep has to say and was not shown yet ([shown] forgets it), or null. */
  fun told(): Txt? {
    val lines = tell.takeIf { it.exists() }?.readLines() ?: return null
    val removed = lines.firstOrNull() == "removed"
    val name = lines.getOrNull(1)?.takeIf { it.isNotEmpty() }
    return when {
      removed && name != null -> txt(R.string.etcd_snapshot_leftover_removed, name)
      removed -> txt(R.string.etcd_snapshot_leftover_removed_unnamed)
      name != null -> txt(R.string.etcd_snapshot_leftover_stays, name)
      else -> txt(R.string.etcd_snapshot_leftover_lost)
    }
  }

  /** The sweep's message was shown: it is not said again. */
  fun shown() {
    tell.delete()
  }

  private val tell = File(file.path + ".told")
}
