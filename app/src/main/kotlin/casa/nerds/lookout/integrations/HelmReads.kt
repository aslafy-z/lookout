package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** The reads of the Helm screens, each run by the data layer. */
object HelmReads {
  private const val METADATA = "application/json;as=PartialObjectMetadataList;g=meta.k8s.io;v=v1,application/json"
  private const val FORBIDDEN = 403

  /**
   * The metadata of the objects Helm stores releases in, by the scope they were listed in
   * (`Access.perScope`): names and labels only, so a Secret's data never leaves the API server.
   * No scope at all means the list was refused everywhere. The whole list comes from the API
   * server's cache (version 0), which may pass over a [limit]: with one, no version is asked.
   */
  private suspend fun stored(kube: KubeClient, storage: HelmStorage, limit: Int? = null): Map<String?, List<HelmStored>> =
    try {
      kube.access.perScope(Listed("", storage.plural)) { namespace ->
        val query = "?labelSelector=" + java.net.URLEncoder.encode(Helm.SELECTOR, "UTF-8") + (limit?.let { "&limit=$it" } ?: "&resourceVersion=0")
        kube.get(KubeClient.collection("/api/v1", storage.plural, namespace) + query, HelmStoredList.serializer(), mapOf("Accept" to METADATA)).items
      }
    } catch (_: ListRefusedException) {
      emptyMap()
    }

  /** Whether the cluster holds a release, asking for one object of each storage at most. */
  suspend fun seen(kube: KubeClient): HelmSeen = coroutineScope {
    val secrets = async { stored(kube, HelmStorage.SECRET, limit = 1) }
    val configMaps = async { runCatching { stored(kube, HelmStorage.CONFIG_MAP, limit = 1) }.getOrDefault(emptyMap()) }
    val inSecrets = secrets.await()
    when {
      inSecrets.values.any { it.isNotEmpty() } || configMaps.await().values.any { it.isNotEmpty() } -> HelmSeen.FOUND
      inSecrets.isEmpty() -> HelmSeen.DENIED
      else -> HelmSeen.NONE
    }
  }

  /** Every release the credentials may list, from both storages. ConfigMaps that cannot be listed hold none as far as this goes. */
  suspend fun releases(kube: KubeClient): HelmList = coroutineScope {
    val secrets = async { stored(kube, HelmStorage.SECRET) }
    val configMaps = async { runCatching { stored(kube, HelmStorage.CONFIG_MAP) }.getOrDefault(emptyMap()) }
    val inSecrets = secrets.await()
    val inConfigMaps = configMaps.await()
    withContext(Dispatchers.Default) {
      val revisions = Helm.revisions(inSecrets.values.flatten(), HelmStorage.SECRET) + Helm.revisions(inConfigMaps.values.flatten(), HelmStorage.CONFIG_MAP)
      HelmList(Helm.fold(revisions), secretsDenied = inSecrets.isEmpty())
    }
  }

  /**
   * What [revision] stores beyond its labels: the one place a release payload is read. The
   * object is asked for by the name Helm gives a revision and decoded only when Helm wrote it
   * ([Helm.decode]); nothing of it is kept but the [HelmPayload].
   */
  suspend fun payload(kube: KubeClient, revision: HelmRevision): HelmPayload {
    val path = KubeClient.collection("/api/v1", revision.storage.plural, revision.namespace) + "/" + revision.storedAs
    val stored =
      try {
        kube.raw(path)
      } catch (e: KubeApiException) {
        if (e.code == FORBIDDEN) refuse(txt(if (revision.storage == HelmStorage.SECRET) R.string.helm_payload_denied_secret else R.string.helm_payload_denied_config_map, revision.namespace)) else throw e
      }
    return withContext(Dispatchers.Default) { Helm.decode(stored, revision.storage) }
  }
}
