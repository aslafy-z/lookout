package casa.nerds.lookout.ui.orbit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.USAGE_WARN
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.FleetLayout
import casa.nerds.lookout.kube.FleetMachine
import casa.nerds.lookout.kube.FleetSite
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.TalosFleetTypesKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.integrations.View
import casa.nerds.lookout.ui.integrations.rememberViews
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant

/**
 * The machines of the cluster, grouped by site (their topology zone): what runs where, what is
 * down, and with Talos each machine's version, unhealthy services and KubeSpan link. Trouble
 * sorts first, at both levels. etcd, Ceph and the Talos resources open from chips above the list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrbitScreen(navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val vm: FleetViewModel = viewModel { FleetViewModel(app) }
  val state by vm.state.collectAsStateWithLifecycle()
  val pulling by vm.pulling.collectAsStateWithLifecycle()
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val talosDetected = found.orEmpty().any { it.kind == IntegrationKind.TALOS }
  // What runs on the machines themselves has its own screen: etcd on the control planes, Ceph on the disks.
  val links = rememberViews().filter { it.kind == IntegrationKind.TALOS || it.kind == IntegrationKind.ROOK_CEPH }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Text(stringResource(R.string.tab_orbit), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp))
    val s = state as? FleetUiState.Ready
    if (s == null) {
      if (state == FleetUiState.NoCluster) Text(stringResource(R.string.events_no_cluster), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
      return@Column
    }
    // A large cluster leaves the cards for rows under folding groups: the rows touch, so what stands above them keeps its own gap.
    val machines = s.machines
    val compact = machines != null && FleetLayout.compact(machines.size)
    val grouping = s.view.grouping ?: remember(machines) { Fleet.grouping(machines.orEmpty()) }
    val groups = remember(machines, grouping, compact) { if (compact) Fleet.groups(machines.orEmpty(), grouping) else emptyList() }
    val gap = if (compact) Modifier.padding(bottom = 8.dp) else Modifier
    PullToRefreshBox(isRefreshing = pulling, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
      BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = gridColumns(maxWidth - 32.dp)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 8.dp)) {
          if (!s.noNodeAccess) item(key = "summary") { Summary(s, compact, vm::grid) }
          if (s.findings.isNotEmpty()) item(key = "health") { FindingLines(s.findings, gap, selectable = true) }
          s.problem?.let { item(key = "problem") { Text(it.line(R.string.events_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = gap) } }
          if (links.isNotEmpty() || s.talos) item(key = "links") { Box(gap) { Links(links, s.talos, navigate) } }
          if (s.noNodeAccess) item(key = "no-node-access") { Text(stringResource(R.string.fleet_no_node_access), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
          if (machines == null) {
            // The problem line above already says why nothing is shown; "reading" only while it is.
            if (s.problem == null) item(key = "loading") { Text(stringResource(R.string.fleet_loading), color = MaterialTheme.colorScheme.onSurfaceVariant) }
          } else if (compact) {
            item(key = "grouping") { GroupingChips(grouping, vm::group) }
            compactFleet(groups, machines.size, s.folds, s.view.grid, columns, s.talos, vm::fold, navigate)
          } else {
            val sites = Fleet.sites(machines)
            sites.forEach { site ->
              // One group with no zone has nothing to tell apart; with Talos the header still carries the KubeSpan links.
              if (sites.size > 1 || site.zone != null || s.talos) item(key = "site-${site.zone}") { SiteHeader(site, s.talos) }
              items(site.machines, key = { "m-" + it.name }) { m -> MachineRow(m, s.talos, navigate) }
            }
          }
          s.usageSource?.takeIf { s.machines != null }?.let { source ->
            item(key = "usage-source") { Text(stringResource(R.string.fleet_usage_source, source), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = if (compact) Modifier.padding(top = 8.dp) else Modifier) }
          }
          // A Talos cluster without a talosconfig: say what pairing one adds.
          if (!s.talos && talosDetected) {
            item(key = "pair") { TextButton(onClick = { navigate(TalosKey) }) { Text(stringResource(R.string.fleet_pair_talos)) } }
          }
        }
      }
    }
  }
}

/** How many machines are ready, in how many sites; in a large cluster ([compact]) the line ends with the way to the grid, or back to the rows. */
@Composable
private fun Summary(s: FleetUiState.Ready, compact: Boolean, onGrid: (Boolean) -> Unit) {
  val sum = s.summary ?: return
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
      listOfNotNull(stringResource(R.string.fleet_ready, sum.ready, sum.machines), sum.sites.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.fleet_sites, it, it) }).joinToString(" · "),
      style = MaterialTheme.typography.bodyMedium,
      color = if (sum.ready < sum.machines) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
    if (compact) TextButton(onClick = { onGrid(!s.view.grid) }) { Text(stringResource(if (s.view.grid) R.string.fleet_rows else R.string.fleet_grid)) }
  }
}

/** Ways to the screens about the machines as a whole, by name: each screen tells its own state. */
@Composable
private fun Links(views: List<View>, talos: Boolean, navigate: (NavKey) -> Unit) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    views.forEach { view -> AssistChip(onClick = { navigate(view.key) }, label = { Text(view.title.text()) }) }
    // One Talos resource type read on every machine, through the type picker.
    if (talos) AssistChip(onClick = { navigate(TalosFleetTypesKey) }, label = { Text(stringResource(R.string.fleet_talos_resources)) })
  }
}

@Composable
private fun SiteHeader(site: FleetSite, talos: Boolean) {
  val links = site.machines.mapNotNull { it.link }
  val down = links.count { it != "up" }
  Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(site.zone ?: stringResource(R.string.sites_no_zone), fontFamily = Mono, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
    if (talos && links.isNotEmpty()) {
      if (down > 0) HealthGlyph(Health.WARN, Modifier.padding(end = 8.dp), size = 10.dp, describe = false)
      Text(
        if (down == 0) stringResource(R.string.fleet_links_up) else pluralStringResource(R.plurals.fleet_links_down, down, down),
        style = MaterialTheme.typography.labelMedium,
        color = if (down == 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
      )
    }
  }
}

/**
 * One machine: what it is and how it is. A tap opens its page; a machine known to run Talos
 * hands over the address the Talos API reaches it at. Its glyph is its [MachineRank]; a machine
 * that is down says so in the failing color, once; a line that says why a machine needs a look
 * is in the first text color, the rest in the second.
 */
@Composable
private fun MachineRow(m: FleetMachine, talos: Boolean, navigate: (NavKey) -> Unit) {
  val now = Instant.now()
  Surface(onClick = { navigate(MachineKey(m.address.takeIf { talos && m.runsTalos }, m.name)) }, shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HealthGlyph(m.rank.health)
        Text(m.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        // "NotReady 5 d" is the status sentence of a machine that is down: it alone takes the failing color.
        val notReady = if (m.ready) null else stringResource(R.string.fleet_not_ready_for, m.notReadyFor?.let(ObjectFacts::age) ?: "?")
        val rest = listOfNotNull(stringResource(R.string.fleet_cordoned).takeIf { m.cordoned }, stringResource(if (m.controlPlane) R.string.fleet_control_plane else R.string.fleet_worker)).joinToString(" · ")
        val failColor = MaterialTheme.colorScheme.error
        Text(
          buildAnnotatedString {
            if (notReady != null) {
              withStyle(SpanStyle(color = failColor)) { append(notReady) }
              append(" · ")
            }
            append(rest)
          },
          style = MaterialTheme.typography.labelMedium,
          color = if (m.cordoned) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Counts(m)
      Usage(m)
      LoadLine(m)
      // What the kubelet says it runs short of, in its words: it is why the machine needs a look.
      if (m.pressures.isNotEmpty()) Text(m.pressures.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
      Text(
        listOfNotNull(m.talosVersion?.let { "Talos $it" } ?: m.kubelet.takeIf { it.isNotEmpty() }, m.address, m.link?.let { stringResource(R.string.fleet_link, it, agoPhrase(m.linkHandshake, now)) }).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = LookoutTheme.colors.textTertiary,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
      )
      // A machine that is not ready already says so in red: one status sentence a row.
      m.talosError?.let { TalosSilent(it, standsAlone = m.ready) }
      FindingLines(m.findings)
      if (m.unhealthyServices.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          m.unhealthyServices.forEach { svc ->
            Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
              Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HealthGlyph(Health.WARN, size = 10.dp)
                Text(svc, fontFamily = Mono, style = MaterialTheme.typography.labelMedium)
              }
            }
          }
        }
      }
    }
  }
}

/**
 * The Talos API of a machine did not answer, or answered and refused: one plain line, [why].
 * What the call said is on the machine's own page, in the sections that read Talos. The line is the status sentence of the
 * row when it [standsAlone], on a machine whose Node is still ready.
 */
@Composable
private fun TalosSilent(why: Txt, standsAlone: Boolean) {
  Text(why.text(), style = MaterialTheme.typography.bodySmall, color = if (standsAlone) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
}

/** CPU and memory in use against what the machine offers; the line stands out from [USAGE_WARN]. */
@Composable
private fun Usage(m: FleetMachine) {
  val cpu = m.cpuPercent
  val memory = m.memoryPercent
  if (cpu == null && memory == null) return
  val parts =
    listOfNotNull(
      cpu?.let { stringResource(R.string.fleet_usage_cpu, it, m.cpu?.text().orEmpty()) },
      memory?.let { stringResource(R.string.fleet_usage_memory, it, m.memory.orEmpty()) },
    )
  val high = (cpu ?: 0) >= USAGE_WARN * 100 || (memory ?: 0) >= USAGE_WARN * 100
  Text(
    parts.joinToString(" · "),
    style = MaterialTheme.typography.bodySmall,
    color = if (high) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    softWrap = false,
    overflow = TextOverflow.Ellipsis,
  )
}

/** The load of a machine with more to run than its CPUs take; nothing while the load is fine. */
@Composable
private fun LoadLine(m: FleetMachine) {
  val level = m.load
  val load = m.load1
  if (level == LoadLevel.OK || load == null) return
  Text(
    stringResource(if (level == LoadLevel.OVERLOADED) R.string.fleet_load_over else R.string.fleet_load_high, "%.1f".format(load), m.cpus),
    style = MaterialTheme.typography.bodySmall,
    maxLines = 1,
    softWrap = false,
    overflow = TextOverflow.Ellipsis,
  )
}

/** Pods against the machine's room, the troubled counted apart; then its capacity. */
@Composable
private fun Counts(m: FleetMachine) {
  Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(
      m.pods?.let { if (m.maxPods != null) stringResource(R.string.fleet_pods_of, it, m.maxPods) else pluralStringResource(R.plurals.fleet_pods, it, it) } ?: stringResource(R.string.fleet_pods_unknown),
      fontFamily = Mono,
      style = MaterialTheme.typography.bodyMedium,
    )
    // Failing pods stand out by weight and the first text color; degraded and pending ones stay quiet.
    if (m.failing > 0) Text(stringResource(R.string.fleet_failing, m.failing), style = MaterialTheme.typography.labelLarge)
    if (m.degraded > 0) Text(stringResource(R.string.fleet_degraded, m.degraded), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (m.pending > 0) Text(stringResource(R.string.fleet_pending, m.pending), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (m.usage == null) Text(listOfNotNull(m.cpu?.text(), m.memory).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
  }
}

