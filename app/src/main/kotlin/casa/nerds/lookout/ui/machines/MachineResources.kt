package casa.nerds.lookout.ui.machines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.Resource
import casa.nerds.lookout.kube.ContainerResources
import casa.nerds.lookout.kube.DeviceGroup
import casa.nerds.lookout.kube.MachineUse
import casa.nerds.lookout.kube.NodeAsks
import casa.nerds.lookout.kube.NodeDisks
import casa.nerds.lookout.kube.NodeResources
import casa.nerds.lookout.kube.NodeRoom
import casa.nerds.lookout.kube.NodeUsage
import casa.nerds.lookout.kube.NodeUsageParse
import casa.nerds.lookout.kube.NodeUsages
import casa.nerds.lookout.kube.PodUses
import casa.nerds.lookout.kube.ResourceLine
import casa.nerds.lookout.kube.Waits
import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.talos.MachineStats
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TopFailed
import casa.nerds.lookout.ui.components.USAGE_WARN
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.components.talosFixes
import casa.nerds.lookout.ui.objects.FullLine
import casa.nerds.lookout.ui.objects.ResourceCard
import casa.nerds.lookout.ui.theme.Mono

/** What the kubelet of the machine [name] says of it and of its pods, one read for all the pages that show some of it; null without a cluster. */
@Composable
internal fun rememberMachineUse(name: String): Resource<MachineUse>? = rememberRead("machine|use|$name", ClusterData.SLOW_POLL) { PodUses.read(kube(), name) }

/** What the pods of the machine [name] ask for, read while the caller shows; null until then. */
@Composable
internal fun nodeAsks(name: String): NodeAsks? {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value ?: return null
  return remember(cluster.key, name) { app.data(cluster).nodeAsks(name) }.collectOnPage().value.value
}

/**
 * What the machine [name] uses now of what it has, and what its [pods] ask for: from the metrics
 * store when it read this machine ([usage]), so it agrees with its charts, else as Talos counts
 * it ([stats], with the [cpu] between two readings), else from metrics-server. [room] is what its
 * Node has, null for a machine without one, which tells its size itself. How full its [disks] are
 * and what it [waits] for come from its kubelet, null while that is not read or may not be. The load, the swap and
 * the cache are Talos's, [devices] those its drivers offer; the load shows folded too once tasks wait. [toldAbove] says the page
 * already tells why the usage cannot be read.
 */
@Composable
internal fun MachineResources(name: String, room: NodeRoom?, stats: Loaded<MachineStats>?, cpu: Double?, usage: Loaded<NodeUsages>?, pods: Int?, devices: List<DeviceGroup>, disks: NodeDisks?, waits: Waits?, navigate: (NavKey) -> Unit, toldAbove: Boolean, retry: (() -> Unit)?) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val asks = if (room != null) nodeAsks(name) else null
  val s = stats?.value
  val read = usage?.value?.byNode?.get(name)
  val source = usage?.value?.sourceOf?.get(name)
  // Talos counts CPU and memory itself: metrics-server is read for a machine that does not.
  val stored = read?.takeIf { s == null || source != NodeUsageParse.METRICS_SERVER }
  val use = stored ?: s?.let { NodeUsage(cpu?.times(it.cores), it.memoryUsed.toDouble()) }
  val size = remember(room, s?.cores, s?.memoryTotal) { roomOf(room, s) }
  val lines =
    remember(size, use, pods, asks, disks) { NodeResources.lines(size, use, pods, asks, disks) } +
      listOfNotNull(s?.takeIf { it.swapTotal > 0 }?.let { ResourceLine(NodeResources.SWAP, it.swapUsed.toDouble(), null, it.swapTotal.toDouble()) })
  // Swap is told folded once it runs out.
  val (told, swap) = lines.partition { it.resource != NodeResources.SWAP || (it.ofLimit ?: 0.0) >= USAGE_WARN }
  val cache = s?.memoryCache?.takeIf { it > 0 && stored == null }
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (stats != null && (stats.error != null || s == null)) StateLine(stats, stringResource(R.string.machine_reading_live), fixes = talosFixes(retry))
    if (lines.isEmpty() && devices.isEmpty()) return@Column
    ResourceCard(
      about = if (use != null) stringResource(R.string.time_now) else "",
      lines = told,
      words = { line ->
        val words = NodeResources.words(line, size, asks)
        val more =
          when {
            line.resource == ContainerResources.MEMORY && cache != null -> txt(R.string.res_cache, ContainerResources.showUse(line.resource, cache.toDouble()))
            line.resource == NodeResources.DISK && disks?.spaceIsBack == true -> txt(R.string.now_node_space_back)
            else -> null
          }
        listOfNotNull(words, more).takeIf { it.isNotEmpty() }?.joined(" \u00b7 ")
      },
      devices = devices,
      navigate = navigate,
      flagged = flagged(s?.takeIf { it.loadLevel != LoadLevel.OK }, back = disks?.spaceIsBack == true),
      waitsOf = { waits },
    ) {
      swap.forEach { line ->
        Hairline()
        FullLine(line, NodeResources.words(line, size, null))
      }
      s?.let {
        Hairline()
        Load(it)
      }
      if (source != null && stored != null) Text(stringResource(R.string.fleet_usage_source, source), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 12.dp))
    }
    val failure = usage?.error
    if (stats == null && failure != null && !toldAbove) TopFailed(failure, read != null, usage.fetchedAt) { app.clusters.selected.value?.let { app.data(it).nodeUsage.refresh(Priority.USER) } }
  }
}

/** The size of the machine: as it tells it itself, then as its Node does. */
private fun roomOf(room: NodeRoom?, s: MachineStats?): NodeRoom {
  val own = s?.let { mapOf(ContainerResources.CPU to it.cores.toDouble(), ContainerResources.MEMORY to it.memoryTotal.toDouble()) }.orEmpty().filterValues { it > 0 }
  return NodeRoom(room?.capacity.orEmpty() + own, room?.allocatable.orEmpty())
}

/** What shows with the section folded: a load to look at ([busy]), and that a disk pressure is about to end ([back]). */
private fun flagged(busy: MachineStats?, back: Boolean): (@Composable () -> Unit)? =
  if (busy == null && !back) null
  else {
    {
      busy?.let { LoadFlag(it) }
      if (back) Text(stringResource(R.string.now_node_space_back), style = MaterialTheme.typography.bodySmall)
    }
  }

/** The load averages over 1, 5 and 15 minutes. */
@Composable
private fun Load(s: MachineStats) {
  Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(stringResource(R.string.machine_load), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
      Selectable { Text("%.2f  %.2f  %.2f".format(s.load1, s.load5, s.load15), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
    }
    Text(stringResource(R.string.machine_load_note, s.cores), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (s.loadLevel != LoadLevel.OK) LoadFlag(s)
  }
}

/** Why the load of the machine asks for a look. */
@Composable
private fun LoadFlag(s: MachineStats) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HealthGlyph(Health.WARN, size = 10.dp)
    Text(stringResource(if (s.loadLevel == LoadLevel.HIGH) R.string.machine_load_high else R.string.machine_load_over, s.cores), style = MaterialTheme.typography.bodySmall)
  }
}
