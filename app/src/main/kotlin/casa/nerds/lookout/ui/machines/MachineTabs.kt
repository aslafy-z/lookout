package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.kube.ContainerResources
import casa.nerds.lookout.kube.DiskParts
import casa.nerds.lookout.kube.NodeDisks
import casa.nerds.lookout.kube.NodeRoom
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.page.pageColumnCount
import casa.nerds.lookout.navigation.LocalPane
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.saidOf
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.objects.OpensChevron
import casa.nerds.lookout.ui.objects.conditionsSection
import casa.nerds.lookout.text.few
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.kube.ConditionReadings
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.kube.ClaimList
import casa.nerds.lookout.kube.PodSort
import casa.nerds.lookout.kube.PodState
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.kube.PodUses
import casa.nerds.lookout.kube.claimsByVolume
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.navigation.TalosFilesKey
import casa.nerds.lookout.navigation.TalosLogKey
import casa.nerds.lookout.navigation.TalosResourceKey
import casa.nerds.lookout.navigation.TalosResourcesKey
import casa.nerds.lookout.navigation.TalosTypesKey
import casa.nerds.lookout.talos.CosiType
import casa.nerds.lookout.talos.DiskSpec
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.MachineStats
import casa.nerds.lookout.talos.ProcessSort
import casa.nerds.lookout.talos.TalosNodeInfo
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.talosCall
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.hasMetricsServer
import casa.nerds.lookout.ui.components.rememberMetricsStore
import casa.nerds.lookout.ui.components.rememberNodeUsage
import casa.nerds.lookout.ui.components.rememberNow
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.talosFixes
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.objects.Facts
import casa.nerds.lookout.ui.objects.ObjectDetail
import casa.nerds.lookout.ui.objects.ValueRows
import casa.nerds.lookout.ui.orbit.FindingLine
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.data.ReadFailure
import java.time.Instant

/**
 * What the page says of the machine first ([state]), the machine now, then its Node. CPU and memory come from the metrics store in use where it
 * read this machine, so they agree with the Metrics tab; else from Talos's own count in [stats]
 * when the machine is read through Talos (its load always is), else from metrics-server where the
 * cluster serves it. The store and metrics-server are read for all machines at once, the read
 * the Machines list shares. The Node ([detail], null for a machine without one) gives what
 * Kubernetes knows of it, its conditions apart from Ready, which is the headline of the page,
 * its taints and labels. [started] is when it last did, unless [state] says that it restarted lately.
 */
@Composable
fun MachineOverview(name: String, state: @Composable () -> Unit, detail: ObjectDetail?, stats: Loaded<MachineStats>?, cpu: Double?, pods: Int?, navigate: (NavKey) -> Unit, pageProblem: ReadFailure? = null, retryStats: (() -> Unit)? = null, started: Instant? = null) {
  val hasStore = rememberMetricsStore() != null
  val top = stats == null && detail != null && (hasStore || hasMetricsServer())
  // Talos counts CPU and memory itself: the shared read is followed for it only where a store may replace them.
  val usage = if (detail != null && (top || hasStore)) rememberNodeUsage() else null
  // The headline tells whether the machine is ready.
  val readings = remember(detail?.conditions) { ConditionReadings.of(detail?.conditions.orEmpty()) }
  val told = detail?.toldConditions.orEmpty() + READY
  val news = ConditionReadings.news(readings, told)
  // One kubelet is asked, for its own disks and what its machine waits for; one that refuses or does not answer leaves them out.
  val measured = if (detail?.room != null) loaded(rememberMachineUse(name)).value else null
  val pressed = readings.any { it.type == NodeDisks.PRESSURE && it.status == "True" }
  val disks = remember(measured, pressed) { measured?.disks?.copy(pressed = pressed) }
  val live: LazyListScope.() -> Unit = {
    item(key = "state") { state() }
    if (news) conditionsSection("conditions", txt(R.string.object_conditions), readings, told)
    if (stats != null || detail?.room != null) item(key = "resources") {
      // A way to the cluster that fails is told once, by the page's strip.
      MachineResources(name, detail?.room, stats, cpu, usage, pods, detail?.devices.orEmpty(), disks, measured?.waits, navigate, toldAbove = pageProblem?.kind?.connection == true && usage?.error?.kind?.connection == true, retry = retryStats)
    }
  }
  val now = rememberNow()
  val facts: LazyListScope.() -> Unit = {
    val page = detail?.page
    val facts = page?.rows.orEmpty() + listOfNotNull(started?.let { txt(R.string.label_started) to ObjectFacts.moment(it, now) }) + detail?.facts.orEmpty()
    if (facts.isNotEmpty()) {
      item(key = "kubernetes-title") { SectionTitle(stringResource(R.string.machine_kubernetes)) }
      item(key = "kubernetes") { Facts(facts) }
    }
  }
  val conditions: LazyListScope.() -> Unit = {
    val page = detail?.page
    if (!news) conditionsSection("conditions", txt(R.string.object_conditions), readings, told)
    val taints = page?.entries.orEmpty()
    if (taints.isNotEmpty()) {
      page?.listTitle?.let { title -> item(key = "taints-title") { SectionTitle(title.text()) } }
      item(key = "taints") {
        Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Selectable(Modifier.padding(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { taints.forEach { Text(it.title, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) } }
          }
        }
      }
    }
  }
  val meta: LazyListScope.() -> Unit = {
    if (detail?.labels.orEmpty().isNotEmpty()) {
      item(key = "labels-title") { SectionTitle(stringResource(R.string.object_labels)) }
      item(key = "labels") { ValueRows(detail?.labels.orEmpty().map { (k, v) -> KeyValue(k, v) }, "labels") }
    }
    if (detail?.annotations.orEmpty().isNotEmpty()) {
      item(key = "annotations-title") { SectionTitle(stringResource(R.string.object_annotations)) }
      item(key = "annotations") { ValueRows(detail?.annotations.orEmpty().map { (k, v) -> KeyValue(k, v) }, "annotations") }
    }
  }
  BoxWithConstraints(Modifier.fillMaxSize()) {
    // A wide pane lays the page in columns, as an object's Overview: what the machine does now and what is wrong with it first, its facts beside them.
    val columns =
      when (if (LocalPane.current.large && detail != null) pageColumnCount(maxWidth) else 1) {
        1 -> listOf(listOf(live, facts, conditions, meta))
        2 -> listOf(listOf(live, conditions), listOf(facts, meta))
        else -> listOf(listOf(live, conditions), listOf(facts), listOf(meta))
      }
    Row(Modifier.fillMaxSize()) {
      columns.forEachIndexed { at, parts ->
        LazyColumn(Modifier.weight(1f).fillMaxHeight(), state = rememberLazyListState(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { parts.forEach { it() } }
      }
    }
  }
}

/** The condition the headline of the page tells. */
private const val READY = "Ready"

/**
 * The pods on the machine, those not running cleanly first: flat rows, each opening its pod.
 * Ordered by a use, each says what it asks for too; on a machine short of that, they are in the
 * order the kubelet evicts them.
 * [pods] is null until [all], the cluster's shared list they are taken from, was read. What each
 * uses comes from the kubelet of the machine, and orders them on demand, or at once when the
 * machine is short of it ([pressures]), as what each waits for does. Without that answer the list is as it is. Ordered by their
 * disk, they come under what fills it, whose rest leads to the files of the machine ([files]). With the
 * [room] its Node has, they are ordered by what they keep without using it too.
 */
@Composable
fun MachinePods(name: String, pods: List<PodSummary>?, all: Loaded<List<PodSummary>>, pressures: List<String>, room: NodeRoom?, navigate: (NavKey) -> Unit, files: (() -> Unit)? = null, retry: (() -> Unit)? = null) {
  val fixes = clusterFixes(navigate, retry)
  val used = loaded(rememberMachineUse(name))
  val uses = used.value?.pods.orEmpty()
  var picked by rememberSaveable { mutableStateOf<PodSort?>(null) }
  val sort = if (used.value == null) PodSort.STATE else picked ?: PodSort.first(pressures)
  val requested = if (sort == PodSort.STATE || sort == PodSort.WAITS) null else nodeAsks(name)
  val asks = requested?.byPod
  val unused = remember(requested, uses, sort, room) { if (sort == PodSort.UNUSED && requested != null && room != null) PodUses.unused(requested, uses, room) else null }
  val evicts = asks != null && sort.evicts(pressures)
  val sorted =
    remember(pods, uses, sort, asks, evicts, unused) {
      pods?.let {
        when {
          unused != null -> PodUses.byUnused(it, unused)
          asks != null && evicts -> PodUses.evicted(it, uses, asks, sort)
          else -> PodUses.sorted(it, uses, sort)
        }
      }
    }
  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
    if (all.error != null || pods == null) item(key = "state") { StateLine(all, stringResource(R.string.machine_reading_pods), fixes = fixes) }
    if (pods?.isEmpty() == true) item(key = "none") { EmptyNote(stringResource(R.string.machine_pods_none), Modifier.padding(vertical = 8.dp)) }
    if (!pods.isNullOrEmpty() && (used.value != null || used.error == null))
      item(key = "sort") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          PodSort.entries
            .filter { s -> (s != PodSort.WAITS || uses.values.any { it.waits != null }) && (s != PodSort.UNUSED || room != null) }
            .forEach { s -> Choice(s == sort, stringResource(labelOf(s)), enabled = used.value != null) { picked = s } }
        }
      }
    if (sort == PodSort.DISK) used.value?.disk?.let { item(key = "parts") { DiskUse(it, files) } }
    if (evicts && !pods.isNullOrEmpty())
      item(key = "evicts") {
        Text(stringResource(R.string.machine_pods_evicts), Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    if (unused != null)
      item(key = "unused") {
        val total = ContainerResources.showUse(unused.resource, unused.total)
        val asked = ContainerResources.showUse(unused.resource, unused.asked)
        val said = stringResource(if (unused.resource == ContainerResources.CPU) R.string.machine_pods_unused_cpu else R.string.machine_pods_unused_memory, total, asked)
        Text(said, Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    itemsIndexed(sorted.orEmpty(), key = { _, p -> "${p.namespace}/${p.name}" }) { i, p ->
      if (i > 0) Hairline()
      Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { navigate(ObjectKey("Pod", p.namespace, p.name)) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        HealthGlyph(
          when (p.state) {
            PodState.OK -> Health.OK
            PodState.FAIL -> Health.FAIL
            PodState.PENDING, PodState.LEAVING -> Health.PENDING
            else -> Health.WARN
          },
          size = 10.dp,
        )
        Column(Modifier.weight(1f)) {
          Text(p.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
          Text(p.namespace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
          // A pod that runs as expected says nothing of its state.
          if (p.state != PodState.OK) Text(p.shownStatus, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          val use = uses["${p.namespace}/${p.name}"]
          val said = if (sort == PodSort.UNUSED) unused?.said("${p.namespace}/${p.name}")?.let(::raw) else use?.let(sort::said)
          if (said != null) Text(said.text(), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
          val asked = asks?.get("${p.namespace}/${p.name}")?.let { requests -> unused?.beside(requests) ?: use?.let { sort.beside(it, requests) } }
          if (asked != null) {
            // More than it asks for is as planned until the machine runs short.
            val color = if (asked.over && evicts) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant
            Text(asked.said.text(), style = MaterialTheme.typography.bodySmall, color = color)
          }
        }
      }
    }
    // Search narrows them further: by namespace, by state, by name.
    if (!pods.isNullOrEmpty()) item(key = "search") { TextButton(onClick = { navigate(SearchKey("on:$name ")) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.machine_pods_search)) } }
  }
}

/** What fills the disk of the machine, the largest part first, each with its share of the disk. The rest opens the [files] where they can be read. */
@Composable
private fun DiskUse(parts: DiskParts, files: (() -> Unit)?) {
  val told = remember(parts) { listOfNotNull(parts.images?.let { R.string.label_images to it }, R.string.label_pods to parts.pods, R.string.disk_rest to parts.rest).sortedByDescending { it.second } }
  Column(Modifier.padding(vertical = 8.dp)) {
    told.forEach { (label, bytes) ->
      val open = files.takeIf { label == R.string.disk_rest }
      Row(
        (if (open != null) Modifier.clickable(onClick = open) else Modifier).fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(ContainerResources.showUse(ContainerResources.MEMORY, bytes.toDouble()), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
          }
          ProgressBar({ parts.share(bytes) })
          if (label == R.string.disk_rest && parts.claims.isNotEmpty())
            Text(stringResource(R.string.disk_rest_claims, few(parts.claims, 3)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open != null) OpensChevron()
      }
    }
  }
}

private fun labelOf(sort: PodSort): Int =
  when (sort) {
    PodSort.STATE -> R.string.machine_pods_state
    PodSort.MEMORY -> R.string.metrics_memory
    PodSort.CPU -> R.string.metrics_cpu
    PodSort.DISK -> R.string.machine_pods_disk
    PodSort.WAITS -> R.string.res_waits
    PodSort.UNUSED -> R.string.machine_pods_unused
  }

/**
 * What only the Talos API tells of the machine reached through [node]: its services, disks,
 * mounts, processes, sockets and resource types, each on its own read and its own line of state,
 * so one that fails holds no other back. [info] is the page's read of the machine, which carries
 * the services; [onOp] asks for a change to the machine.
 */
@Composable
fun MachineSystem(node: String?, name: String, info: Loaded<TalosNodeInfo>, readOnly: Boolean, navigate: (NavKey) -> Unit, retryInfo: (() -> Unit)? = null, onOp: (TalosOp) -> Unit) {
  val data = rememberClusterData()
  val disksRead = rememberRead("machine|disks|$node") { talosCall { talos().list(CosiType.DISKS, node).map { it.spec(DiskSpec.serializer()) }.filter { it.physical } } }
  val catalogRead = data?.talosCatalog
  val mountsRead = remember(data, node) { data?.talosMounts(node) }
  var memoryOpen by rememberSaveable { mutableStateOf(false) }
  // Processes and sockets are long lists that move: they are read only while their section is open.
  var processesOpen by rememberSaveable { mutableStateOf(false) }
  var processSort by rememberSaveable { mutableStateOf(ProcessSort.MEMORY) }
  var allProcesses by rememberSaveable { mutableStateOf(false) }
  var socketsOpen by rememberSaveable { mutableStateOf(false) }
  var allSockets by rememberSaveable { mutableStateOf(false) }
  val processesRead = if (processesOpen) remember(data, node, processSort) { data?.talosProcesses(node, processSort) } else null
  val socketsRead = if (socketsOpen) remember(data, node, allSockets) { data?.talosSockets(node, allSockets) } else null
  val mounts = loaded(mountsRead)
  // The claims name the volumes among the mounts: read only when there is one, and only to name it.
  val claimsRead = if (mounts.value?.any { it.volume != null } == true) rememberRead("machine|claims-by-volume", ClusterData.SLOW_POLL) { claimsByVolume(kube().get("/api/v1/persistentvolumeclaims?resourceVersion=0", ClaimList.serializer()).items) } else null
  val claims = loaded(claimsRead).value.orEmpty()
  val processes = loaded(processesRead)
  val sockets = loaded(socketsRead)
  val disks = loaded(disksRead)
  // The read the page takes its findings from.
  val smart = loaded(remember(data, node) { data?.talosHealth(node) }).value?.disks.orEmpty()
  val catalog = loaded(catalogRead)
  val retryDisks = rememberPull(disksRead)
  val retryCatalog = rememberPull(catalogRead)
  val retryMounts = rememberPull(mountsRead)
  val retryProcesses = rememberPull(processesRead)
  val retrySockets = rememberPull(socketsRead)

  val now = rememberNow()

  LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    item { SectionTitle(stringResource(R.string.machine_services)) }
    if (info.error != null || info.value == null) item { StateLine(info, stringResource(R.string.machine_reading_services), fixes = talosFixes(retryInfo)) }
    // The ones at fault first.
    val unhealthy = info.value?.unhealthyServices.orEmpty().toSet()
    items(info.value?.services.orEmpty().sortedBy { it.id !in unhealthy }, key = { "svc-" + it.id }) { s ->
      val ok = s.id !in unhealthy
      // A service row opens its log.
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().clickable { navigate(TalosLogKey(node, name, s.id)) },
      ) {
        HealthGlyph(if (ok) Health.OK else Health.WARN)
        Column(Modifier.weight(1f)) {
          Text(s.id, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
          (s.why ?: s.lastMessage.ifEmpty { null })?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4) }
        }
        // Since Talos last wrote about one that is not up: a service that waits writes again each time a part of what it waits for comes.
        val lasts = s.eventAt?.takeIf { !s.settled }?.let { ago(it, now) }
        Text(listOfNotNull(s.state, lasts).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // A row control: it acts on this service, not on the page.
        val restart = stringResource(R.string.talos_restart)
        TextButton(onClick = { onOp(TalosOp.ServiceRestart(node, s.id)) }, enabled = !readOnly, modifier = Modifier.heightIn(min = 48.dp).saidOf(restart, s.id)) { Text(restart) }
      }
    }
    item { SectionTitle(stringResource(R.string.machine_disks)) }
    if (disks.error != null || disks.value == null) item { StateLine(disks, stringResource(R.string.machine_reading_disks), fixes = talosFixes(retryDisks)) }
    if (disks.value?.isEmpty() == true) item { EmptyNote(stringResource(R.string.machine_no_disks)) }
    itemsIndexed(disks.value.orEmpty(), key = { _, d -> "disk-" + d.devPath }) { i, d ->
      if (i > 0) Hairline(Modifier.padding(bottom = 8.dp))
      val health = smart[d.devPath]
      Selectable(Modifier.fillMaxWidth()) {
        Column(if (health == null) Modifier else Modifier.fillMaxWidth().clickable { navigate(TalosResourceKey(node, name, FleetHealth.SMART, health.disk)) }.heightIn(min = 48.dp)) {
          Text("${d.devPath.removePrefix("/dev/")} · ${d.prettySize}", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
          Text(listOfNotNull(d.model, d.transport, if (d.rotational) "HDD" else "SSD").joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          health?.fault?.let { FindingLine(stringResource(R.string.disk_check_fails, it.causes().text()), warn = true) }
          health?.facts()?.takeIf { it.isNotEmpty() }?.let { Text(it.joined(" · ").text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
      }
    }
    mounts(mounts, claims, memoryOpen, { memoryOpen = !memoryOpen }, retryMounts) { navigate(TalosFilesKey(node, name, it.mountedOn)) }
    processes(processes, processesOpen, { processesOpen = !processesOpen }, processSort, { processSort = it }, allProcesses, { allProcesses = true }, retryProcesses)
    sockets(sockets, socketsOpen, { socketsOpen = !socketsOpen }, allSockets, { allSockets = it }, retrySockets)
    item { SectionTitle(stringResource(R.string.machine_resources)) }
    if (catalog.error != null || catalog.value == null) item { StateLine(catalog, stringResource(R.string.machine_reading_types), fixes = talosFixes(retryCatalog)) }
    catalog.value?.let { c ->
      item { ResourceShortcuts(c, onType = { navigate(TalosResourcesKey(node, name, it.type)) }, onAll = { navigate(TalosTypesKey(node, name)) }) }
    }
  }
}
