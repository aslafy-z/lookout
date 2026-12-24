package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/** What the sizes of the folders of a machine count: what is on its disks, and not what is only mounted there. */
object FolderSizes {
  /** Where the kubelet mounts the volumes of pods: other disks, some across the network. */
  private val VOLUMES = setOf("/var/lib/kubelet/pods", "/var/lib/kubelet/plugins")

  /** The kernel makes these up, and /run is memory with the files of every container mounted in it. */
  private val NO_DISK = setOf("/dev", "/proc", "/run", "/sys")

  /** Why the folder at [path] is not counted; null when it is. */
  fun leftOut(path: String): Txt? =
    when (path) {
      in VOLUMES -> txt(R.string.files_size_volumes)
      in NO_DISK -> txt(R.string.files_size_no_disk)
      else -> null
    }

  /** Whether a folder left out is somewhere under [path]. */
  fun partial(path: String): Boolean = (VOLUMES + NO_DISK).any { it.startsWith(path.trimEnd('/') + "/") }

  /** The folders of [entries] to count. */
  fun counted(entries: List<TalosFileEntry>): List<TalosFileEntry> = entries.filter { it.isDir && it.refused == null && leftOut(it.path) == null }

  /** [entries] with the largest first, by the [sizes] of the folders and those of the files; the ones without a size stay last, in their order. */
  fun largestFirst(entries: List<TalosFileEntry>, sizes: Map<String, Long>): List<TalosFileEntry> =
    entries.sortedByDescending { e -> if (e.isDir) sizes[e.path] ?: -1L else if (e.link != null || e.refused != null) -1L else e.size }

  /**
   * The bytes under the folder at [path]: [walk] counts a whole tree, and one that holds a
   * folder left out is counted by its parts, as [list] gives them. Null when the machine cannot read it.
   */
  suspend fun of(path: String, list: suspend (String) -> List<TalosFileEntry>, walk: suspend (String) -> Long?): Long? {
    if (!partial(path)) return walk(path)
    val entries = list(path)
    return entries.filter { !it.isDir && it.link == null && it.refused == null }.sumOf { it.size } + counted(entries).sumOf { of(it.path, list, walk) ?: 0L }
  }
}
