package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.VersionOf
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
  /** A metrics read is one section of a page: it gives up sooner than a chart would. */
  private const val METRICS_TIMEOUT_MS = 8_000L

  /**
   * The block pools, filesystems and object stores of the cluster in [namespace]. A kind the
   * cluster serves at no version Lookout knows ([versionOf]) has none; a kind that fails to read,
   * a 404 included, fails the list.
   */
  suspend fun pools(client: KubeClient, versionOf: VersionOf, namespace: String): List<CephPoolRow> = coroutineScope {
    CephPoolKind.entries
      .map { kind ->
        async {
          val version = versionOf(Ceph.GROUP, kind.kind) ?: return@async emptyList()
          CephPools.rows(kind, client.raw("/apis/${Ceph.GROUP}/$version/namespaces/$namespace/${kind.plural}"), namespace)
        }
      }
      .awaitAll()
      .flatten()
  }

  /** One pool, filesystem or object store at [version]. */
  suspend fun pool(client: KubeClient, version: String, kind: CephPoolKind, namespace: String, name: String): JsonObject = client.raw("/apis/${Ceph.GROUP}/$version/namespaces/$namespace/${kind.plural}/$name")

  suspend fun osdParts(client: KubeClient, namespace: String): CephOsdParts = coroutineScope {
    val pods = async { client.listPods(namespace, Ceph.OSD_SELECTOR).items }
    val deployments = async { items(client.raw("/apis/apps/v1/namespaces/$namespace/deployments?labelSelector=app%3Drook-ceph-osd")) }
    CephOsdParts(pods.await(), deployments.await())
  }

  /** The pods of Rook's toolbox in [namespace], where `ceph` commands run; one on its way out is none. */
  suspend fun tools(client: KubeClient, namespace: String): List<KubePod> = client.listPods(namespace, "app=rook-ceph-tools").items.filter { it.metadata.deletionTimestamp == null }

  suspend fun storageClasses(client: KubeClient): List<JsonObject> = items(client.raw("/apis/storage.k8s.io/v1/storageclasses"))

  /** The last value of every series of [CephMetrics.QUERY] in [store]. */
  suspend fun series(client: KubeClient, store: Integration): List<Series> = Prom(client, store).range(CephMetrics.QUERY, Duration.ofMinutes(2), points = 2, timeoutMs = METRICS_TIMEOUT_MS)

  private fun items(list: JsonObject): List<JsonObject> = (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
}
