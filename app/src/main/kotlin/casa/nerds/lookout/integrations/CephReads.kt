package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import java.time.Duration
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** The pods and the Deployments Rook runs the OSDs of one cluster in. */
data class CephOsdParts(val pods: List<KubePod>, val deployments: List<JsonObject>)

/** The reads of the Ceph screens, each run by the data layer as a keyed read. */
object CephReads {
  private const val API = "/apis/${Ceph.GROUP}/v1"

  /** A metrics read is one section of a page: it gives up sooner than a chart would. */
  private const val METRICS_TIMEOUT_MS = 8_000L

  /** The block pools, filesystems and object stores of the cluster in [namespace]. A kind the cluster does not serve has none. */
  suspend fun pools(client: KubeClient, namespace: String): List<CephPoolRow> = coroutineScope {
    CephPoolKind.entries
      .map { kind ->
        async {
          try {
            CephPools.rows(kind, client.raw("$API/namespaces/$namespace/${kind.plural}"), namespace)
          } catch (e: KubeApiException) {
            if (e.code == 404) emptyList() else throw e
          }
        }
      }
      .awaitAll()
      .flatten()
  }

  suspend fun pool(client: KubeClient, kind: CephPoolKind, namespace: String, name: String): JsonObject = client.raw("$API/namespaces/$namespace/${kind.plural}/$name")

  suspend fun osdParts(client: KubeClient, namespace: String): CephOsdParts = coroutineScope {
    val pods = async { client.listPods(namespace, Ceph.OSD_SELECTOR).items }
    val deployments = async { items(client.raw("/apis/apps/v1/namespaces/$namespace/deployments?labelSelector=app%3Drook-ceph-osd")) }
    CephOsdParts(pods.await(), deployments.await())
  }

  suspend fun storageClasses(client: KubeClient): List<JsonObject> = items(client.raw("/apis/storage.k8s.io/v1/storageclasses"))

  /** The last value of every series of [CephMetrics.QUERY] in [store]. */
  suspend fun series(client: KubeClient, store: Integration): List<Series> = Prom(client, store).range(CephMetrics.QUERY, Duration.ofMinutes(2), points = 2, timeoutMs = METRICS_TIMEOUT_MS)

  private fun items(list: JsonObject): List<JsonObject> = (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
}
