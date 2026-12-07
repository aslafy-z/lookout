package casa.nerds.lookout.store

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import android.content.Context
import casa.nerds.lookout.talos.ResolvedTalosContext
import casa.nerds.lookout.talos.TalosCertificate
import casa.nerds.lookout.talos.Talosconfig
import casa.nerds.lookout.talos.TalosconfigException
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * A talosconfig context the user imported, addressed by the file it came from. [certificate] is
 * what its client certificate says of itself, null when the context has a [problem].
 */
data class StoredTalos(val fileId: String, val context: String, val endpoints: List<String>, val problem: String?, val certificate: TalosCertificate? = null) {
  val key: String
    get() = "$fileId/$context"
}

/**
 * Imported talosconfigs, encrypted at rest, and which context each Kubernetes cluster uses for
 * the Talos API (its pairing, keyed by [StoredCluster.key]).
 */
class TalosStore(context: Context, private val box: KeystoreBox = KeystoreBox()) {

  private val dir = File(context.filesDir, "talosconfigs").apply { mkdirs() }
  private val single = File(context.filesDir, "talosconfig.enc")
  private val prefs = context.getSharedPreferences("talos-pairs", Context.MODE_PRIVATE)

  private val _configs = MutableStateFlow<List<StoredTalos>>(emptyList())
  val configs: StateFlow<List<StoredTalos>> = _configs.asStateFlow()

  private val _pairs = MutableStateFlow<Map<String, String>>(emptyMap())

  /** Cluster key to [StoredTalos.key], or to [NONE] for a cluster told to use none. */
  val pairs: StateFlow<Map<String, String>> = _pairs.asStateFlow()

  private val loaded = CompletableDeferred<Unit>()

  suspend fun load() =
    withContext(Dispatchers.IO) {
      // The one-file layout of earlier builds becomes the first imported file.
      if (single.exists()) single.renameTo(File(dir, "${UUID.randomUUID()}.enc"))
      refresh()
      loaded.complete(Unit)
    }

  suspend fun awaitLoaded() = loaded.await()

  /**
   * Validates and stores [text]; pairs its current context with [cluster] when given. Returns
   * the contexts found. A file with the same contexts and endpoints is replaced in place.
   */
  suspend fun import(text: String, cluster: String?): List<String> =
    withContext(Dispatchers.IO) {
      val config = Talosconfig.parse(text)
      val current = config.context ?: config.contexts.keys.firstOrNull() ?: throw TalosconfigException(txt(R.string.talosconfig_no_context))
      config.resolve(current)
      val shape = config.contexts.map { (name, c) -> name to c.endpoints }.toSet()
      val id =
        _configs.value.groupBy { it.fileId }.entries.firstOrNull { (_, cs) -> cs.map { it.context to it.endpoints }.toSet() == shape }?.key
          ?: UUID.randomUUID().toString()
      File(dir, "$id.enc").writeBytes(box.seal(text.toByteArray()))
      refresh()
      if (cluster != null) pair(cluster, "$id/$current")
      config.contexts.keys.toList()
    }

  /** Pairs [cluster] with the context [talos], or with none: that choice is kept too, so [resolveFor] pairs nothing in its place. */
  fun pair(cluster: String, talos: String?) {
    val choice = talos ?: NONE
    prefs.edit().putString(cluster, choice).apply()
    _pairs.value = _pairs.value + (cluster to choice)
  }

  /** Drops the pairings of clusters that are gone. */
  fun forget(clusters: Collection<String>) {
    prefs.edit().apply { clusters.forEach(::remove) }.apply()
    _pairs.value = _pairs.value - clusters.toSet()
  }

  /**
   * Removes the context [talos] from the phone: its file is stored again without it, at its
   * place in the list, or deleted when that was its last context. A cluster paired with it is
   * told to use none.
   */
  suspend fun remove(talos: StoredTalos) =
    withContext(Dispatchers.IO) {
      val file = File(dir, "${talos.fileId}.enc")
      val left = runCatching { Talosconfig.parse(open(talos.fileId)).without(talos.context) }.getOrNull()
      if (left == null) {
        file.delete()
      } else {
        // The list is in the order the files came in, told by this time.
        val stored = file.lastModified()
        file.writeBytes(box.seal(left.toByteArray()))
        file.setLastModified(stored)
      }
      val pairs = unpaired(_pairs.value, talos.key)
      prefs.edit().apply { pairs.forEach { (cluster, choice) -> putString(cluster, choice) } }.apply()
      refresh()
    }

  /**
   * The Talos context paired with [cluster], whose kubeconfig context is [kubeContext]. Without
   * a pairing, a talosconfig context named like the cluster (`admin@lab` and `lab`, as
   * talosctl writes them) is paired on first use. A cluster told to use none stays without.
   */
  suspend fun resolveFor(cluster: String, kubeContext: String): ResolvedTalosContext? =
    withContext(Dispatchers.IO) {
      val key =
        _pairs.value[cluster]?.also { if (it == NONE) return@withContext null }
          ?: kubeContext.substringAfter('@', "").takeIf { it.isNotEmpty() }?.let { name ->
            _configs.value.singleOrNull { it.context == name && it.problem == null }?.key?.also { pair(cluster, it) }
          }
          ?: return@withContext null
      val fileId = key.substringBefore('/')
      runCatching { Talosconfig.parse(open(fileId)).resolve(key.substringAfter('/')) }.getOrNull()
    }

  companion object {
    /** The pairing of a cluster whose owner picked no talosconfig. */
    const val NONE = ""

    /** [pairs] once the context [gone] has left the phone: a cluster that used it uses none, the others keep theirs. */
    fun unpaired(pairs: Map<String, String>, gone: String): Map<String, String> = pairs.mapValues { (_, choice) -> if (choice == gone) NONE else choice }
  }

  private fun open(fileId: String): String = box.open(File(dir, "$fileId.enc").readBytes()).decodeToString()

  private fun refresh() {
    _configs.value =
      dir.listFiles { f -> f.name.endsWith(".enc") }.orEmpty().sortedBy { it.lastModified() }.flatMap { file ->
        val id = file.name.removeSuffix(".enc")
        val config = runCatching { Talosconfig.parse(open(id)) }.getOrNull() ?: return@flatMap emptyList()
        config.contexts.keys.map { name ->
          val resolved = runCatching { config.resolve(name) }
          val context = resolved.getOrNull()
          StoredTalos(id, name, context?.endpoints.orEmpty(), resolved.exceptionOrNull()?.message, context?.let { TalosCertificate.read(it.certificatePem) })
        }
      }
    _pairs.value = prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
  }
}
