package casa.nerds.lookout.talos

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt

/** What the sizes of the folders of a machine count: what is on its disks, and not what is only mounted there. */
object FolderSizes {
  /** Where the kubelet first mounts the volumes of the CSI drivers: other disks, some across the network. */
  private const val PLUGINS = "/var/lib/kubelet/plugins"

  /**
   * What it mounts again in the folder of a pod: its volumes by their plugin, and the parts of
   * them that containers take. The emptyDir volumes are the plain folders of a disk of the machine.
   */
  private val IN_A_POD = Regex("/var/lib/kubelet/pods/[^/]+/(volume-subpaths|volumes/(?!kubernetes\\.io~empty-dir(/|$))[^/]+)(/.*)?")

  /** The folders above those: of all pods, of one, and of its volumes. */
  private val OF_PODS = Regex("/var/lib/kubelet/pods(/[^/]+(/volumes)?)?")

  /** The kernel makes these up, and /run is memory with the files of every container mounted in it. */
  private val NO_DISK = setOf("/dev", "/proc", "/run", "/sys")

  /** Why the folder at [path] is not counted, itself or one above it left out; null when it is. */
  fun leftOut(path: String): Txt? =
    when {
      under(path, PLUGINS) || IN_A_POD.matches(path) -> txt(R.string.files_size_volumes)
      NO_DISK.any { under(path, it) } -> txt(R.string.files_size_no_disk)
      else -> null
    }

  private fun under(path: String, folder: String) = path == folder || path.startsWith("$folder/")

  /** Whether a folder left out may be somewhere under [path]. */
  fun partial(path: String): Boolean = OF_PODS.matches(path) || (NO_DISK + PLUGINS).any { it.startsWith(path.trimEnd('/') + "/") }

  /** The folders of [entries] to count. */
  fun counted(entries: List<TalosFileEntry>): List<TalosFileEntry> = entries.filter { it.isDir && it.refused == null && leftOut(it.path) == null }

  /** [entries] with the largest first, by the [sizes] of the folders and those of the files; the ones without a size stay last, in their order. */
  fun largestFirst(entries: List<TalosFileEntry>, sizes: Map<String, Long>): List<TalosFileEntry> =
    entries.sortedByDescending { e -> if (e.isDir) sizes[e.path] ?: -1L else if (e.link != null || e.refused != null) -1L else e.size }

  /**
   * The bytes under the folder at [path]: [walk] counts a whole tree, and one that holds a
   * folder left out is counted by its parts, as [list] gives them. Null when the machine cannot
   * read it, as [list] and [walk] say; one that goes away meanwhile below it counts for nothing.
   */
  suspend fun of(path: String, list: suspend (String) -> List<TalosFileEntry>?, walk: suspend (String) -> Long?): Long? {
    if (!partial(path)) return walk(path)
    val entries = list(path) ?: return null
    return entries.filter { !it.isDir && it.link == null && it.refused == null }.sumOf { it.size } + counted(entries).sumOf { of(it.path, list, walk) ?: 0L }
  }
}
