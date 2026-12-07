package casa.nerds.lookout.ui.machines

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import casa.nerds.lookout.kube.ClaimList
import casa.nerds.lookout.kube.claimsByVolume
import casa.nerds.lookout.navigation.LinkTarget
import casa.nerds.lookout.navigation.Links
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.TalosFilesKey
import casa.nerds.lookout.navigation.TalosLogKey
import casa.nerds.lookout.navigation.TalosResourcesKey
import casa.nerds.lookout.navigation.TalosTypesKey
import casa.nerds.lookout.talos.CosiType
import casa.nerds.lookout.talos.DiskSpec
import casa.nerds.lookout.talos.ProcessSort
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.talosCall
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.NodeMetrics
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.ScrollEdge
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.MetricsSource
import casa.nerds.lookout.ui.components.metricsSource
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.shell.TalosDebugSheet
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

/**
 * A Talos machine. The page shows at once with what the Kubernetes node already told; the Talos
 * API then fills live numbers, services, disks, mounts, processes, sockets and resource types,
 * each on its own read and its own line of state, so a machine that does not answer never holds
 * the page back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MachineScreen(key: MachineKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val data = rememberClusterData()
  val infoRead = rememberRead("machine|info|${key.node}") { talosCall { talos().node(key.node) } }
  val disksRead = rememberRead("machine|disks|${key.node}") { talosCall { talos().list(CosiType.DISKS, key.node).map { it.spec(DiskSpec.serializer()) }.filter { it.physical } } }
  val catalogRead = data?.talosCatalog
  val statsRead = remember(data, key.node) { data?.talosStats(key.node) }
  val mountsRead = remember(data, key.node) { data?.talosMounts(key.node) }
  // Processes and sockets are long lists that move: they are read only while their section is open.
  var processesOpen by rememberSaveable { mutableStateOf(false) }
  var processSort by rememberSaveable { mutableStateOf(ProcessSort.MEMORY) }
  var allProcesses by rememberSaveable { mutableStateOf(false) }
  var socketsOpen by rememberSaveable { mutableStateOf(false) }
  var allSockets by rememberSaveable { mutableStateOf(false) }
  val processesRead = if (processesOpen) remember(data, key.node, processSort) { data?.talosProcesses(key.node, processSort) } else null
  val socketsRead = if (socketsOpen) remember(data, key.node, allSockets) { data?.talosSockets(key.node, allSockets) } else null
  val stats = loaded(statsRead)
  val cpu = cpuUsage(stats)
  val mounts = loaded(mountsRead)
  // The claims name the volumes among the mounts: read only when there is one, and only to name it.
  val claimsRead = if (mounts.value?.any { it.volume != null } == true) rememberRead("machine|claims-by-volume", ClusterData.SLOW_POLL) { claimsByVolume(kube().get("/api/v1/persistentvolumeclaims?resourceVersion=0", ClaimList.serializer()).items) } else null
  val claims = loaded(claimsRead).value.orEmpty()
  val processes = loaded(processesRead)
  val sockets = loaded(socketsRead)
  val info = loaded(infoRead)
  val disks = loaded(disksRead)
  val catalog = loaded(catalogRead)
  val kubeNode = loaded(data?.nodes).value?.firstOrNull { it.metadata.name == key.name }
  // Node metrics are keyed by the Kubernetes node name, which Talos sets to the hostname.
  // Talos tells this machine's load, CPU and memory now; metrics add something only as charts over
  // time, from a metrics store, never metrics-server's reading of the same moment.
  val metrics = metricsSource() == MetricsSource.STORE && app.clusters.selected.value != null

  val readOnlyKeys by app.clusters.readOnly.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val readOnly = selected?.key in readOnlyKeys
  var debugShell by remember { mutableStateOf(false) }
  var talosOp by remember { mutableStateOf<TalosOp?>(null) }
  var notice by remember { mutableStateOf<String?>(null) }
  val listState = rememberLazyListState()

  var pulling by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val pull: () -> Unit = {
    pulling = true
    scope.launch {
      try {
        listOfNotNull(infoRead, disksRead, catalogRead, statsRead, mountsRead, processesRead, socketsRead).map { it.refresh(Priority.USER) }.awaitAll()
      } finally {
        pulling = false
      }
    }
  }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(key.name, key.node ?: stringResource(R.string.machine_endpoint), onBack, titleIsData = true, subtitleIsData = key.node != null) {
      CopyMenu(
        key.name,
        listOfNotNull(
          stringResource(R.string.copy_name) to { key.name },
          key.node?.let { address -> stringResource(R.string.copy_address) to { address } },
          stringResource(R.string.copy_link) to { Links.text(LinkTarget.Machine(key.name), selected?.context) },
        ),
      )
    }
    ScrollEdge(listState)
    PullToRefreshBox(isRefreshing = pulling, onRefresh = pull, modifier = Modifier.weight(1f)) {
      LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
          val controlPlane = kubeNode?.isControlPlane ?: info.value?.runsEtcd
          val role = controlPlane?.let { stringResource(if (it) R.string.machine_control_plane else R.string.machine_worker) }
          Surface(shape = RoundedCornerShape(24.dp), color = LookoutTheme.colors.machineContainer, modifier = Modifier.fillMaxWidth()) {
            Selectable(Modifier.padding(16.dp)) {
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(info.value?.version?.let { stringResource(R.string.machine_talos, it) } ?: stringResource(R.string.machine_talos_unknown), style = MaterialTheme.typography.titleLarge, color = LookoutTheme.colors.onMachineContainer)
                Text(listOfNotNull(info.value?.arch, info.value?.platform, role).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.onMachineContainer)
              }
            }
          }
        }
        // Says nothing once the Talos API answered.
        if (info.error != null || info.value == null) item { StateLine(info, stringResource(R.string.machine_reading)) }
        item { LiveStats(stats, cpu) }
        if (metrics) item { NodeMetrics(key.name) }
        item { Text(stringResource(R.string.machine_services), style = MaterialTheme.typography.titleSmall) }
        // Why the services are missing is on the line under the header.
        if (info.value == null) item { Note(stringResource(if (info.error == null) R.string.machine_reading_services else R.string.machine_not_read)) }
        items(info.value?.services.orEmpty(), key = { "svc-" + it.id }) { s ->
          val ok = s.healthy != false && s.state in setOf("Running", "Finished")
          // A service row opens its log.
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth().clickable { navigate(TalosLogKey(key.node, key.name, s.id)) },
          ) {
            HealthGlyph(if (ok) Health.OK else Health.WARN)
            Column(Modifier.weight(1f)) {
              Text(s.id, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
              if (s.lastMessage.isNotEmpty()) Text(s.lastMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            Text(s.state, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // A row control: it acts on this service, not on the page.
            TextButton(onClick = { talosOp = TalosOp.ServiceRestart(key.node, s.id) }, enabled = !readOnly, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.talos_restart)) }
          }
        }
        item { Text(stringResource(R.string.machine_disks), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
        if (disks.error != null || disks.value == null) item { StateLine(disks, stringResource(R.string.machine_reading_disks)) }
        if (disks.value?.isEmpty() == true) item { Note(stringResource(R.string.machine_no_disks)) }
        items(disks.value.orEmpty(), key = { "disk-" + it.devPath }) { d ->
          Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Selectable(Modifier.padding(12.dp)) {
              Column {
                Text("${d.devPath.removePrefix("/dev/")} · ${d.prettySize}", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
                Text(listOfNotNull(d.model, d.transport, if (d.rotational) "HDD" else "SSD").joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          }
        }
        mounts(mounts, claims) { navigate(TalosFilesKey(key.node, key.name, it.mountedOn)) }
        processes(processes, processesOpen, { processesOpen = !processesOpen }, processSort, { processSort = it }, allProcesses, { allProcesses = true })
        sockets(sockets, socketsOpen, { socketsOpen = !socketsOpen }, allSockets, { allSockets = it })
        item { Text(stringResource(R.string.machine_resources), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
        if (catalog.error != null || catalog.value == null) item { StateLine(catalog, stringResource(R.string.machine_reading_types)) }
        catalog.value?.let { c ->
          item { ResourceShortcuts(c, onType = { navigate(TalosResourcesKey(key.node, key.name, it.type)) }, onAll = { navigate(TalosTypesKey(key.node, key.name)) }) }
        }
      }
    }
    ActionBar(
      listOf(
        PageAction(stringResource(R.string.machine_dmesg), ActionRole.READ) { navigate(TalosLogKey(key.node, key.name, null)) },
        PageAction(stringResource(R.string.machine_files), ActionRole.READ) { navigate(TalosFilesKey(key.node, key.name, "/")) },
        PageAction(stringResource(R.string.talos_debug), ActionRole.CHANGE, enabled = !readOnly) { debugShell = true },
        PageAction(stringResource(R.string.talos_reboot), ActionRole.CHANGE, enabled = !readOnly) { talosOp = TalosOp.Reboot(key.node) },
      ),
      reason = if (readOnly) stringResource(R.string.read_only_reason) else null,
      notice = notice,
    )
  }
  talosOp?.let { op ->
    // Only a machine known to hold no etcd member skips the quorum guard: a worker, by its node or by its services.
    val worker = kubeNode?.isControlPlane == false || info.value?.runsEtcd == false
    TalosOpSheet(
      op,
      key.name,
      guarded = (op is TalosOp.Reboot && !worker) || (op is TalosOp.ServiceRestart && op.service == ETCD),
      drainNode = kubeNode?.takeIf { op is TalosOp.Reboot && it.isReady }?.metadata?.name,
    ) { answer ->
      talosOp = null
      if (answer != null) {
        notice = answer
        infoRead?.refresh(Priority.USER)
      }
    }
  }
  if (debugShell) {
    TalosDebugSheet(
      key.node,
      key.name,
      onOpen = {
        debugShell = false
        navigate(it)
      },
      onCancel = { debugShell = false },
    )
  }
}

/** The Talos service whose restart takes a member away from etcd for a moment. */
private const val ETCD = "etcd"

/** What a read last told, or an empty state when there is no cluster to read from. */
@Composable
fun <T> loaded(resource: Resource<T>?): Loaded<T> = resource?.state?.collectAsStateWithLifecycle()?.value ?: Loaded()

/** The state of one read on one line: why it failed, or [reading] while it has not answered. */
@Composable
fun StateLine(state: Loaded<*>, reading: String) {
  val error = state.error
  if (error != null) Selectable { Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } else Note(reading)
}

@Composable
fun Note(text: String, modifier: Modifier = Modifier) {
  Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}
