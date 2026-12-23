package casa.nerds.lookout.ui.integrations

import java.time.Instant
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.Ceph
import casa.nerds.lookout.integrations.CephCluster
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.HelmReleasesKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.kube.ClusterAutoscaler
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** A screen to open from a list of views: its name and where it leads. [kind] is the integration that adds it. */
data class View(val title: Txt, val key: NavKey, val kind: IntegrationKind)

/** Argo CD applications in a line: how many are synced, of how many. */
data class AppsLine(val synced: Int, val total: Int)

/** Ceph in a line: its health without the `HEALTH_` prefix, and how full it is in percent. */
data class CephLine(val health: String, val fill: Int?, val warn: Boolean)

object Views {

  /**
   * etcd opens through a control plane, so only with a talosconfig paired: one in [nodes] that
   * reports Talos when there is one, as the Talos API answers for no other. While the nodes are
   * [unread] it opens through the talosconfig's endpoint, which Talos wants a control plane.
   */
  fun etcdKey(talosPaired: Boolean, nodes: List<KubeNode>?, unread: Boolean = false): EtcdKey? {
    if (!talosPaired) return null
    if (nodes == null && unread) return EtcdKey(null)
    val controlPlanes = nodes?.filter { it.isControlPlane }.orEmpty()
    return (controlPlanes.firstOrNull { it.runsTalos } ?: controlPlanes.firstOrNull())?.let { EtcdKey(it.address) }
  }

  /** The views of a cluster, in the order every list shows them: one per integration found and turned on. */
  fun list(found: List<Integration>, disabled: Set<String>, etcd: EtcdKey?): List<View> {
    fun active(kind: IntegrationKind) = found.any { it.kind == kind && it.id !in disabled && !it.unread }
    return buildList {
      if (active(IntegrationKind.ARGO_CD)) add(View(txt(R.string.view_argo_apps), ArgoAppsKey, IntegrationKind.ARGO_CD))
      if (active(IntegrationKind.ROOK_CEPH)) add(View(raw("Ceph"), CephKey, IntegrationKind.ROOK_CEPH))
      if (active(IntegrationKind.HELM)) add(View(txt(R.string.helm_title), HelmReleasesKey, IntegrationKind.HELM))
      if (active(IntegrationKind.ALERTMANAGER)) add(View(txt(R.string.alerts_title), AlertsKey, IntegrationKind.ALERTMANAGER))
      if (active(IntegrationKind.KARPENTER)) add(View(txt(R.string.view_node_pools), SearchKey(Search.withKind("", "NodePool")), IntegrationKind.KARPENTER))
      // Cluster Autoscaler opens on the status it publishes; known by its Service alone, it has none.
      found.firstOrNull { it.kind == IntegrationKind.CLUSTER_AUTOSCALER && it.id !in disabled && !it.unread }?.namespace?.let { ns ->
        add(View(raw("Cluster Autoscaler"), ObjectKey("ConfigMap", ns, ClusterAutoscaler.STATUS), IntegrationKind.CLUSTER_AUTOSCALER))
      }
      if (etcd != null) add(View(raw("etcd"), etcd, IntegrationKind.TALOS))
    }
  }

  fun apps(apps: List<ArgoApp>) = AppsLine(apps.count { it.sync == "Synced" }, apps.size)

  /** The CephCluster that needs a look first, the one the Ceph screen opens on; null when none reports its health. */
  fun ceph(clusters: List<CephCluster>, now: Instant = Instant.now()): CephLine? {
    val first = Ceph.byTrouble(clusters, now).firstOrNull() ?: return null
    val ceph = first.status.ceph
    val health = ceph.health ?: return null
    val capacity = ceph.capacity
    val old = health == "HEALTH_OK" && Ceph.uncheckedSince(first, now) != null
    return CephLine(if (old) OLD else health.removePrefix("HEALTH_"), if (capacity.bytesTotal > 0) (capacity.bytesUsed * 100 / capacity.bytesTotal).toInt() else null, old || health != "HEALTH_OK")
  }

  /** What the tile says of a health that was fine and that nobody checks any more. */
  private const val OLD = "OLD"
}

/**
 * The views of [cluster], which must be the one in use, following what is found, switched and
 * paired. Names and destinations only: none of their lists is read.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun viewsOf(app: LookoutApplication, cluster: StoredCluster): Flow<List<View>> {
  val data = app.data(cluster)
  val paired =
    flow {
        app.talos.awaitLoaded()
        emitAll(combine(app.talos.pairs, app.talos.configs) { _, _ -> data.hasTalos() })
      }
      .distinctUntilChanged()
  val etcd =
    paired
      .flatMapLatest { talos -> if (!talos) flowOf(null) else data.nodes.state.map { Views.etcdKey(true, it.value, unread = it.error != null) } }
      .distinctUntilChanged()
  return combine(app.integrations.found, app.integrations.disabled, etcd) { found, disabled, key -> Views.list(found.orEmpty(), disabled, key) }.distinctUntilChanged().flowOn(Dispatchers.Default)
}

/** The views of the cluster in use, for a screen that links to them; empty when none is selected. */
@Composable
fun rememberViews(): List<View> {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return emptyList()
  val views by remember(cluster.key) { viewsOf(app, cluster) }.collectAsStateWithLifecycle(emptyList())
  return views
}
