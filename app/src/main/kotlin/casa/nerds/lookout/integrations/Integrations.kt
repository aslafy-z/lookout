package casa.nerds.lookout.integrations

import android.content.Context
import casa.nerds.lookout.kube.KubeClient
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer

/** Integrations found in the selected cluster, and which ones the user turned off. */
class Integrations(context: Context) {

  private val prefs = context.getSharedPreferences("integrations", Context.MODE_PRIVATE)
  private val _found = MutableStateFlow<List<Integration>?>(null)
  val found: StateFlow<List<Integration>?> = _found.asStateFlow()
  private val _disabled = MutableStateFlow<Set<String>>(emptySet())
  val disabled: StateFlow<Set<String>> = _disabled.asStateFlow()
  private var cluster: String? = null

  /** Drops the choices kept for clusters that are gone. */
  fun forget(clusters: Collection<String>) = prefs.edit().apply { clusters.forEach(::remove) }.apply()

  fun use(cluster: String?) {
    this.cluster = cluster
    _found.value = null
    _disabled.value = cluster?.let { prefs.getStringSet(it, null) }?.toSet() ?: emptySet()
  }

  fun isEnabled(i: Integration) = i.id !in _disabled.value

  fun setEnabled(i: Integration, enabled: Boolean) {
    val c = cluster ?: return
    val next = if (enabled) _disabled.value - i.id else _disabled.value + i.id
    _disabled.value = next
    prefs.edit().putStringSet(c, next).apply()
  }

  /** The first enabled integration of these kinds, in the order given. */
  fun active(vararg kinds: IntegrationKind): Integration? =
    kinds.firstNotNullOfOrNull { k -> _found.value.orEmpty().firstOrNull { it.kind == k && isEnabled(it) } }

  /** The integrations found so far, discovering them first if that has not finished. */
  suspend fun ready(client: KubeClient): List<Integration> = _found.value ?: discover(client)

  suspend fun discover(client: KubeClient): List<Integration> = coroutineScope {
    val groups = async { runCatching { client.get("/apis", ApiGroupList.serializer()).groups.map { it.name }.toSet() }.getOrDefault(emptySet()) }
    val services =
      async {
        runCatching { client.get("/api/v1/services", ServiceList.serializer()).items.map { ServiceInfo(it.metadata.namespace, it.metadata.name, it.spec.ports.map { p -> p.port }) } }
          .getOrDefault(emptyList())
      }
    val all = Discovery.fromServices(services.await()) + Discovery.fromGroups(groups.await())
    // VictoriaMetrics answers the Prometheus API, so a Prometheus found next to it starts off.
    if (_disabled.value.isEmpty() && cluster != null && all.any { it.kind == IntegrationKind.VICTORIA_METRICS }) {
      all.filter { it.kind == IntegrationKind.PROMETHEUS }.forEach { setEnabled(it, false) }
    }
    _found.value = all
    all
  }

  companion object {
    suspend fun alerts(client: KubeClient, am: Integration): List<AmAlert> =
      client.get(am.service!!.proxyPath("/api/v2/alerts?active=true&silenced=true&inhibited=false"), ListSerializer(AmAlert.serializer()))

    suspend fun argoApps(client: KubeClient): List<ArgoApp> = client.get("/apis/argoproj.io/v1alpha1/applications", ArgoAppList.serializer()).items

    suspend fun cephClusters(client: KubeClient): List<CephCluster> = client.get("/apis/ceph.rook.io/v1/cephclusters", CephClusterList.serializer()).items

    suspend fun cephPools(client: KubeClient): List<CephPool> = client.get("/apis/ceph.rook.io/v1/cephblockpools", CephPoolList.serializer()).items
  }
}
