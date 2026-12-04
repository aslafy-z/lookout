package casa.nerds.lookout.store

import android.content.Context
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.kube.KubeconfigException
import casa.nerds.lookout.kube.ResolvedContext
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** A kubeconfig context the user imported, addressed by the file it came from. */
data class StoredCluster(val fileId: String, val context: String, val server: String?, val problem: String?)

/** Imported kubeconfigs, encrypted at rest, and which context is in use. */
class ClusterStore(context: Context, private val box: KeystoreBox = KeystoreBox()) {

  private val dir = File(context.filesDir, "kubeconfigs").apply { mkdirs() }
  private val prefs = context.getSharedPreferences("clusters", Context.MODE_PRIVATE)

  private val _clusters = MutableStateFlow<List<StoredCluster>>(emptyList())
  val clusters: StateFlow<List<StoredCluster>> = _clusters.asStateFlow()

  private val _selected = MutableStateFlow<StoredCluster?>(null)
  val selected: StateFlow<StoredCluster?> = _selected.asStateFlow()

  private val loaded = CompletableDeferred<Unit>()

  suspend fun load() =
    withContext(Dispatchers.IO) {
      refresh()
      loaded.complete(Unit)
    }

  /** Waits for the stored configs to be read at start-up, so screens never see a false "none". */
  suspend fun awaitLoaded() = loaded.await()

  /** Validates and stores [text]; returns the contexts found. Selects one if none is in use. */
  suspend fun import(text: String): List<String> =
    withContext(Dispatchers.IO) {
      val config = Kubeconfig.parse(text)
      if (config.contexts.isEmpty()) throw KubeconfigException("This kubeconfig has no context")
      val id = UUID.randomUUID().toString()
      File(dir, "$id.enc").writeBytes(box.seal(text.toByteArray()))
      refresh()
      if (_selected.value == null) {
        val pick = config.currentContext ?: config.contexts.first().name
        _clusters.value.firstOrNull { it.fileId == id && it.context == pick && it.problem == null }?.let(::select)
      }
      config.contexts.map { it.name }
    }

  fun select(cluster: StoredCluster) {
    prefs.edit().putString(KEY_SELECTED, "${cluster.fileId}/${cluster.context}").apply()
    _selected.value = cluster
  }

  suspend fun remove(fileId: String) =
    withContext(Dispatchers.IO) {
      File(dir, "$fileId.enc").delete()
      if (_selected.value?.fileId == fileId) prefs.edit().remove(KEY_SELECTED).apply()
      refresh()
    }

  suspend fun resolve(cluster: StoredCluster): ResolvedContext =
    withContext(Dispatchers.IO) { read(cluster.fileId).resolve(cluster.context) }

  private fun read(fileId: String): Kubeconfig =
    Kubeconfig.parse(box.open(File(dir, "$fileId.enc").readBytes()).decodeToString())

  private fun refresh() {
    val all =
      dir.listFiles { f -> f.name.endsWith(".enc") }.orEmpty().sortedBy { it.lastModified() }.flatMap { file ->
        val id = file.name.removeSuffix(".enc")
        val config = runCatching { read(id) }.getOrNull() ?: return@flatMap emptyList()
        config.contexts.map { named ->
          val resolved = runCatching { config.resolve(named.name) }
          StoredCluster(
            fileId = id,
            context = named.name,
            server = resolved.getOrNull()?.server,
            problem = resolved.exceptionOrNull()?.message,
          )
        }
      }
    _clusters.value = all
    val wanted = prefs.getString(KEY_SELECTED, null)
    _selected.value = all.firstOrNull { "${it.fileId}/${it.context}" == wanted }
  }

  private companion object {
    const val KEY_SELECTED = "selected"
  }
}
