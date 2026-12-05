package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.CephCluster
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.navigation.AlertsKey
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.theme.LookoutTheme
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

/**
 * A screen to open from a list of views: where it leads and, when read, what it shows in a few
 * words. [warn] marks a status that wants a look. [kind] is the integration that adds it, null
 * for a screen of the app itself.
 */
data class View(val title: String, val key: NavKey, val kind: IntegrationKind? = null, val status: String? = null, val warn: Boolean = false)

/** What the shared lists hold for the status lines; null where nothing was read. */
data class ViewFacts(val apps: List<ArgoApp>? = null, val ceph: List<CephCluster>? = null, val alerts: List<AmAlert>? = null, val etcdMembers: Int? = null)

/** Argo CD applications in a line: how many are synced, and whether one needs a look. */
data class AppsLine(val synced: Int, val total: Int, val warn: Boolean)

/** Ceph in a line: its health without the `HEALTH_` prefix, and how full it is in percent. */
data class CephLine(val health: String, val fill: Int?, val warn: Boolean)

object Views {

  /** etcd opens through a control plane, so only with a talosconfig paired and one in [nodes]. */
  fun etcdKey(talosPaired: Boolean, nodes: List<KubeNode>?): EtcdKey? =
    if (!talosPaired) null else nodes?.firstOrNull { it.isControlPlane }?.let { EtcdKey(it.internalIp) }

  /** The views of a cluster, in the order every list shows them: one per integration found and turned on. */
  fun list(found: List<Integration>, disabled: Set<String>, etcd: EtcdKey?, facts: ViewFacts = ViewFacts()): List<View> {
    fun active(kind: IntegrationKind) = found.any { it.kind == kind && it.id !in disabled }
    return buildList {
      if (active(IntegrationKind.ARGO_CD)) {
        val line = facts.apps?.let(::apps)
        add(View("Argo CD apps", ArgoAppsKey, IntegrationKind.ARGO_CD, line?.let { "${it.synced}/${it.total} synced" }, line?.warn == true))
      }
      if (active(IntegrationKind.ROOK_CEPH)) {
        val line = facts.ceph?.let(::ceph)
        add(View("Ceph", CephKey, IntegrationKind.ROOK_CEPH, line?.let { l -> listOfNotNull(l.health, l.fill?.let { "$it% full" }).joinToString(" · ") }, line?.warn == true))
      }
      if (active(IntegrationKind.ALERTMANAGER)) {
        val firing = facts.alerts?.count { !it.silenced }
        add(View("Alerts", AlertsKey, IntegrationKind.ALERTMANAGER, firing?.let { "$it firing" }, (firing ?: 0) > 0))
      }
      if (etcd != null) add(View("etcd", etcd, IntegrationKind.TALOS, facts.etcdMembers?.let { if (it == 1) "1 member" else "$it members" }))
    }
  }

  fun apps(apps: List<ArgoApp>) =
    AppsLine(apps.count { it.sync == "Synced" }, apps.size, apps.any { it.health == "Degraded" || it.health == "Missing" || it.sync == "OutOfSync" })

  /** The first CephCluster, as Rook runs one per cluster; null when there is none. */
  fun ceph(clusters: List<CephCluster>): CephLine? {
    val ceph = clusters.firstOrNull()?.status?.ceph ?: return null
    val health = ceph.health ?: return null
    val capacity = ceph.capacity
    return CephLine(health.removePrefix("HEALTH_"), if (capacity.bytesTotal > 0) (capacity.bytesUsed * 100 / capacity.bytesTotal).toInt() else null, health != "HEALTH_OK")
  }
}

/**
 * The views of [cluster], which must be the one in use, following what is found, switched and
 * paired. With [live], each carries its status line: the shared list behind every view shown is
 * read while this is collected.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun viewsOf(app: LookoutApplication, cluster: StoredCluster, live: Boolean): Flow<List<View>> {
  val data = app.data(cluster)
  val paired =
    flow {
        app.talos.awaitLoaded()
        emitAll(combine(app.talos.pairs, app.talos.configs) { _, _ -> data.hasTalos() })
      }
      .distinctUntilChanged()
  val etcd =
    paired
      .flatMapLatest { talos -> if (!talos) flowOf(null) else data.nodes.state.map { it.value }.distinctUntilChanged { a, b -> a === b }.map { Views.etcdKey(true, it) } }
      .distinctUntilChanged()
  val base = combine(app.integrations.found, app.integrations.disabled, etcd) { found, disabled, key -> Triple(found.orEmpty(), disabled, key) }.distinctUntilChanged()
  return base
    .flatMapLatest { (found, disabled, key) ->
      val plain = Views.list(found, disabled, key)
      if (!live) return@flatMapLatest flowOf(plain)
      fun shows(kind: IntegrationKind) = plain.any { it.kind == kind }
      combine(
        if (shows(IntegrationKind.ARGO_CD)) data.argoApps.state.map { it.value } else flowOf(null),
        if (shows(IntegrationKind.ROOK_CEPH)) data.cephClusters.state.map { it.value } else flowOf(null),
        if (shows(IntegrationKind.ALERTMANAGER)) data.alerts.state.map { it.value?.second } else flowOf(null),
        if (key != null) data.etcdMembers(key.node).state.map { it.value?.size } else flowOf(null),
      ) { apps, ceph, alerts, members ->
        Views.list(found, disabled, key, ViewFacts(apps, ceph, alerts, members))
      }
    }
    .distinctUntilChanged()
    .flowOn(Dispatchers.Default)
}

/** The views of the cluster in use, for a screen that lists them; empty when none is selected. */
@Composable
fun rememberViews(live: Boolean = true): List<View> {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return emptyList()
  val views by remember(cluster.key, live) { viewsOf(app, cluster, live) }.collectAsStateWithLifecycle(emptyList())
  return views
}

/** A view to open, on one line: its title, then what it shows right now. */
@Composable
fun ViewRow(view: View, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
    Row(Modifier.padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(view.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
      view.status?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = if (view.warn) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}
