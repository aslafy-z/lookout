package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.CephCluster
import casa.nerds.lookout.integrations.CephPool
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.healthOf
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

private data class CephView(val cluster: CephCluster, val pools: List<CephPool>, val filesystems: List<CephPool>, val objectStores: List<CephPool>, val osds: List<KubePod>)

@Composable
fun CephScreen(onBack: () -> Unit) {
  val noCluster = stringResource(R.string.ceph_no_cluster)
  val ceph =
    rememberRead("ceph") {
      val client = kube()
      val cluster = Integrations.cephClusters(client).firstOrNull() ?: error(noCluster)
      val pools = runCatching { Integrations.cephPools(client) }.getOrDefault(emptyList())
      val filesystems = runCatching { Integrations.cephPools(client, "cephfilesystems") }.getOrDefault(emptyList())
      val objectStores = runCatching { Integrations.cephPools(client, "cephobjectstores") }.getOrDefault(emptyList())
      val osds = runCatching { client.listPods(cluster.metadata.namespace, "app=rook-ceph-osd").items }.getOrDefault(emptyList())
      CephView(cluster, pools, filesystems, objectStores, osds)
    }
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.ceph_title), stringResource(R.string.ceph_subtitle), onBack)
    WhenOn(IntegrationKind.ROOK_CEPH) { LoadContent(ceph) { v ->
      val status = v.cluster.status
      val cap = status.ceph.capacity
      LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusPill(status.ceph.health ?: status.phase ?: "Unknown", healthOf(status.ceph.health))
            Text(listOfNotNull(v.cluster.metadata.namespace, status.version?.version?.let { "v$it" }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        val checks = status.ceph.details.entries.sortedBy { if (it.value.severity == "HEALTH_ERR") 0 else 1 }
        items(checks, key = { it.key }) { (code, check) ->
          Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              HealthGlyph(if (check.severity == "HEALTH_ERR") Health.FAIL else Health.WARN, Modifier.padding(top = 4.dp))
              Column {
                Text(check.message, style = MaterialTheme.typography.bodyMedium)
                Text(code, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
        if (cap.bytesTotal > 0) {
          item {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
              Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.ceph_capacity, bytes(cap.bytesUsed.toDouble()), bytes(cap.bytesTotal.toDouble())), style = MaterialTheme.typography.titleSmall)
                LinearProgressIndicator(progress = { cap.bytesUsed.toFloat() / cap.bytesTotal }, modifier = Modifier.fillMaxWidth())
              }
            }
          }
        }
        if (v.osds.isNotEmpty()) {
          item { Text(stringResource(R.string.ceph_osds), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
          item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              v.osds.groupBy { it.spec.nodeName ?: "unscheduled" }.toSortedMap().forEach { (node, pods) ->
                val up = pods.count { it.status.phase == "Running" }
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                  Column(Modifier.padding(12.dp)) {
                    Text(node, fontFamily = Mono, style = MaterialTheme.typography.labelLarge, color = LookoutTheme.colors.onMachineContainer)
                    Text(stringResource(R.string.ceph_osd_count, up, pods.size), style = MaterialTheme.typography.bodySmall, color = if (up < pods.size) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant)
                  }
                }
              }
            }
          }
        }
        listOf(R.string.ceph_pools to v.pools, R.string.ceph_filesystems to v.filesystems, R.string.ceph_object_stores to v.objectStores).forEach { (title, list) ->
          if (list.isEmpty()) return@forEach
          item(key = "title-$title") { Text(stringResource(title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
          items(list, key = { "$title-" + it.metadata.name }) { p ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 4.dp)) {
              HealthGlyph(healthOf(p.status?.phase))
              Text(p.metadata.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
              Text(p.status?.phase.orEmpty(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
      }
    } }
  }
}

