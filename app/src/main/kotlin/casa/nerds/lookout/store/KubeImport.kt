package casa.nerds.lookout.store

/**
 * Where the contexts of an imported kubeconfig go among the stored ones. A context stored under
 * the same name for the same server is the same cluster: it takes the new credentials where it
 * is, so its key stays, and with it all that is kept per cluster (the read-only switch, its name
 * and color, its pins, its Talos pairing). [taken] has those contexts, by the stored file that
 * holds them.
 */
data class KubeImport(
  val taken: Map<String, Set<String>>,
  /** The contexts no stored file holds. */
  val added: Set<String>,
  /** The stored file the [added] contexts join, as the same kubeconfig grown; null for a file of their own. */
  val home: String?,
) {
  /** The contexts stored already, which keep their settings. */
  val known: Set<String>
    get() = taken.values.flatten().toSet()

  companion object {
    /** The plan for a kubeconfig whose contexts are [incoming], each name with its server, given what is [stored]. */
    fun plan(stored: List<StoredCluster>, incoming: Map<String, String?>): KubeImport {
      val files = stored.filter { !it.demo }.groupBy { it.fileId }
      val taken = files.mapValues { (_, contexts) -> contexts.filter { it.context in incoming && incoming[it.context] == it.address }.map { it.context }.toSet() }.filterValues { it.isNotEmpty() }
      val added = incoming.keys - taken.values.flatten().toSet()
      // A file holds one context of a name: another server's under the same name keeps the new one out.
      val home = taken.entries.sortedByDescending { it.value.size }.firstOrNull { (id, _) -> files.getValue(id).none { it.context in added } }?.key
      return KubeImport(taken, added, home.takeIf { added.isNotEmpty() })
    }
  }
}
