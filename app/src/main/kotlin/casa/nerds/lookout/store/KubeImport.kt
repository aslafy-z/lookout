package casa.nerds.lookout.store

import casa.nerds.lookout.kube.KubeWay
import casa.nerds.lookout.kube.ServerAddress
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Where the contexts of an imported kubeconfig go among the stored ones. A context stored under
 * the same name for the same server is the same cluster ([same]): it takes the new credentials where it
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
  /** The stored clusters of other servers under the name of an [added] context, by that name: the same cluster at another address, or another one. */
  val namesakes: Map<String, List<StoredCluster>> = emptyMap(),
) {
  /** The contexts stored already, which keep their settings. */
  val known: Set<String>
    get() = taken.values.flatten().toSet()

  /** Whether [cluster] takes the credentials of this kubeconfig. */
  fun takes(cluster: StoredCluster): Boolean = cluster.context in taken[cluster.fileId].orEmpty()

  companion object {
    /** The plan for a kubeconfig whose contexts are [incoming], each name with its server, and reached by [ways], given what is [stored]. */
    fun plan(stored: List<StoredCluster>, incoming: Map<String, String?>, ways: Map<String, KubeWay?> = emptyMap()): KubeImport {
      val files = stored.filter { !it.demo }.groupBy { it.fileId }
      val taken = files.mapValues { (_, contexts) -> contexts.filter { it.context in incoming && same(it, incoming[it.context], ways[it.context]) }.map { it.context }.toSet() }.filterValues { it.isNotEmpty() }
      val added = incoming.keys - taken.values.flatten().toSet()
      // A file holds one context of a name: another server's under the same name keeps the new one out.
      val home = taken.entries.sortedByDescending { it.value.size }.firstOrNull { (id, _) -> files.getValue(id).none { it.context in added } }?.key
      val namesakes = stored.filter { !it.demo && it.context in added }.groupBy { it.context }
      return KubeImport(taken, added, home.takeIf { added.isNotEmpty() }, namesakes)
    }

    /**
     * Whose sign-in opens by itself after an import that left the clusters [signedOut], by key: the one
     * in use ([selected]), or the only one. The others wait for their Sign in button.
     */
    fun toSignIn(signedOut: List<String>, selected: String?): String? = signedOut.singleOrNull() ?: signedOut.firstOrNull { it == selected }

    /**
     * Whether a context of the name of [stored], at [server] and reached by [way], is that same
     * cluster. Every k3s and kind writes the address of the device itself under one name: there,
     * the CA tells two clusters apart.
     */
    fun same(stored: StoredCluster, server: String?, way: KubeWay?): Boolean =
      sameServer(server, stored.address) && (server == null || !ServerAddress.here(server) || way == null || stored.way == null || way.ca == stored.way.ca)

    /** Whether [a] and [b] are one server, written with its default port or without. */
    fun sameServer(a: String?, b: String?): Boolean = a == b || (a != null && b != null && a.toHttpUrlOrNull().let { it != null && it == b.toHttpUrlOrNull() })
  }
}
