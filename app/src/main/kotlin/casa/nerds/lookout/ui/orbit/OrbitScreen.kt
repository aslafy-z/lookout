package casa.nerds.lookout.ui.orbit

import casa.nerds.lookout.ui.search.SearchAction
import casa.nerds.lookout.navigation.SettingsKey
import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.BorderStroke
import casa.nerds.lookout.navigation.isSelected
import casa.nerds.lookout.navigation.OfferRest
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.LocalPageReads
import casa.nerds.lookout.ui.components.PullToRead
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.USAGE_WARN
import casa.nerds.lookout.kube.NodeUsage
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import casa.nerds.lookout.kube.FleetGrouping
import casa.nerds.lookout.kube.FleetLayoutChoice
import casa.nerds.lookout.kube.FleetList
import casa.nerds.lookout.kube.FleetLayout
import casa.nerds.lookout.kube.FleetMachine
import casa.nerds.lookout.kube.FleetSite
import casa.nerds.lookout.kube.NodeUsages
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Duration
import java.time.Instant
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.ui.components.StaleStrip
import casa.nerds.lookout.ui.now.PressureWords
import casa.nerds.lookout.ui.settings.PoolLabelSheet

/**
 * The machines of the cluster, grouped by site (their topology zone), or by pool when the label
 * chosen for the cluster names the pools: what runs where, what is
 * down, and with Talos each machine's version, unhealthy services and KubeSpan link. Trouble
 * sorts first, at both levels.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrbitScreen(navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val page = LocalPageReads.current
  val vm: FleetViewModel = viewModel { FleetViewModel(app, page) }
  val state by vm.state.collectAsStateWithLifecycle()
  val found by app.integrations.found.collectAsStateWithLifecycle()
  val talosDetected = found.orEmpty().any { it.kind == IntegrationKind.TALOS }
  // The label that names the pools, asked from the menu of the view as from the cluster's page.
  var labeling by rememberSaveable { mutableStateOf(false) }
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  // Only for the cluster on screen: right after a switch, the list may still be the one before.
  selected?.takeIf { labeling && it.key == (state as? FleetUiState.Ready)?.key }?.let { cluster -> key(cluster.key) { PoolLabelSheet(app, cluster) { labeling = false } } }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val pane = LocalPane.current
    // The magnifier lines up with the title's top: the header keeps the title's height.
    Row(verticalAlignment = Alignment.Top) {
      Text(stringResource(R.string.tab_orbit), style = if (pane.compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f).padding(start = if (pane.compact) 12.dp else 16.dp, end = 16.dp, top = 16.dp))
      if (!pane.compact && !pane.clusterInRail) SearchAction(Modifier.padding(top = 12.dp, end = 8.dp))
    }
    val s = state as? FleetUiState.Ready
    if (s == null) {
      if (state == FleetUiState.NoCluster) EmptyNote(stringResource(R.string.events_no_cluster), Modifier.padding(16.dp), stringResource(R.string.events_open_fleet)) { navigate(SettingsKey) }
      return@Column
    }
    // A large cluster leaves the cards for rows under folding groups: the rows touch, so what stands above them keeps its own gap.
    val machines = s.machines
    val alone = s.aloneShown
    val count = alone?.size ?: machines?.size
    // Beside the page of a machine its card would say the same twice: the list is flat rows, as a large cluster's.
    val compact = count != null && (FleetLayout.compact(count, s.view.shownAs) || pane.beside)
    val grouping = s.view.grouping ?: remember(machines) { Fleet.grouping(machines.orEmpty()) }
    val groups = remember(machines, grouping, compact) { if (compact) Fleet.groups(machines.orEmpty(), grouping) else emptyList() }
    val gap = if (compact) Modifier.padding(bottom = 8.dp) else Modifier
    // Beside the list, before the person opens anything: the machine that most needs a look, whatever group it is in.
    OfferRest(s.key, settled = s.restSettled, machines, alone, s.talos, s.talosKnown, s.talosWaited, s.podsByMachine != null, s.podsFailed, s.nodesUnread) { s.restRows() }
    val side = if (pane.compact) 4.dp else 16.dp
    val fixes = clusterFixes(navigate, vm::refresh)
    // The live Talos roster stands over rows held from an earlier run: they are neither dated nor counted.
    val overHeld = alone != null && s.nodesHeld
    // Machines read before stay, dated by the list that failed, while it cannot be read again.
    val staleSince = s.problemSince?.takeIf { machines != null && !overHeld }
    StaleStrip(staleSince?.let { since -> s.problem?.toNotice()?.stale(Instant.ofEpochMilli(since)) }, fixes)
    PullToRead(vm::refresh, Modifier.fillMaxSize()) {
      BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = gridColumns(maxWidth - side * 2)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = side, end = side, top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 8.dp)) {
          if (!s.noNodeAccess && !pane.compact && !overHeld) item(key = "summary") { Summary(s, compact, grouping, vm::group, vm::layout) { labeling = true } }
          if (s.findings.isNotEmpty() && !pane.compact) item(key = "health") { FindingLines(s.findings, gap, selectable = true) }
          // Nothing read of that list: a page of nothing tells it whole, one that shows machines (Talos alone, nodes without
          // pods) tells it as a part.
          s.problem?.takeIf { staleSince == null }?.let { p ->
            item(key = "problem") { NoticeView(p.toNotice(if (machines == null && alone == null) Scope.PAGE else Scope.SECTION), if (pane.compact) gap.padding(horizontal = 8.dp) else gap, fixes = fixes) }
          }
          s.nodesRefused?.let { refused -> item(key = "no-node-access") { NoticeView(refused, if (pane.compact) gap.padding(horizontal = 8.dp) else gap, fixes = fixes) } }
          if (alone != null) {
            aloneFleet(alone, rows = compact, narrow = pane.compact, navigate)
          } else if (machines == null) {
            // The problem line above already says why nothing is shown; "reading" only while it is.
            if (s.problem == null) item(key = "loading") { Reading(stringResource(R.string.fleet_loading), style = MaterialTheme.typography.bodyMedium) }
          } else if (compact) {
            compactFleet(groups, machines.size, s.folds, s.view.grid, columns, s.talos, vm::fold, navigate)
          } else {
            val sites = Fleet.sites(machines)
            sites.forEach { site ->
              // One group with no zone or pool has nothing to tell apart; with Talos the header still carries the KubeSpan links.
              if (sites.size > 1 || site.name != null || s.talos) item(key = "site-${site.pool}-${site.name}") { SiteHeader(site, s.talos) }
              items(site.machines, key = { "m-" + it.name }) { m -> MachineRow(m, s.talos, navigate) }
            }
          }
          s.usage?.takeIf { s.machines != null && it.sources.isNotEmpty() && !pane.compact }?.let { usage ->
            item(key = "usage-source") { Text(usageSourceLine(usage), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = if (compact) Modifier.padding(top = 8.dp) else Modifier) }
          }
          // A Talos cluster without a talosconfig: say what pairing one adds.
          if (!s.talos && talosDetected && !pane.compact) {
            item(key = "pair") { TextButton(onClick = { navigate(TalosKey) }) { Text(stringResource(R.string.fleet_pair_talos)) } }
          }
        }
      }
    }
  }
}

/** Where the usage of the rows was read: the source of most, then the other and how many machines it read. */
@Composable
private fun usageSourceLine(usage: NodeUsages): String {
  val main = usage.sources.first()
  val other = usage.sources.getOrNull(1) ?: return stringResource(R.string.fleet_usage_source, main)
  val count = usage.sourceOf.values.count { it != main }
  return pluralStringResource(R.plurals.fleet_usage_sources, count, main, other, count)
}

/**
 * How many machines are ready, in how many sites, or how many values of the label chosen for the
 * cluster the machines carry while the list groups by it; the line ends with the menu of its view
 * ([ViewMenu]).
 */
@Composable
private fun Summary(s: FleetUiState.Ready, compact: Boolean, grouping: FleetGrouping, onGroup: (FleetGrouping) -> Unit, onLayout: (FleetLayoutChoice) -> Unit, onLabel: () -> Unit) {
  val sum = s.summary ?: return
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(
      listOfNotNull(
          stringResource(R.string.fleet_ready, sum.ready, sum.machines),
          sum.label?.takeIf { !compact || grouping == FleetGrouping.POOL }?.let { pluralStringResource(R.plurals.fleet_label_values, sum.values, sum.values) }
            ?: sum.sites.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.fleet_sites, it, it) },
        )
        .joinToString(" · "),
      style = MaterialTheme.typography.bodyMedium,
      color = if (sum.ready < sum.machines) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.weight(1f),
    )
    // Beside a page there are no cards: the menu offers what the list may be there.
    val beside = LocalPane.current.beside
    val layouts = if (beside) listOf(FleetLayoutChoice.ROWS, FleetLayoutChoice.GRID) else FleetLayoutChoice.entries
    ViewMenu(compact, grouping, layouts, if (beside) FleetLayoutChoice.of(FleetList.ROWS, s.view.grid) else s.view.layout, onGroup, onLayout, onLabel)
  }
}

@Composable
private fun SiteHeader(site: FleetSite, talos: Boolean) {
  val links = site.machines.mapNotNull { it.link }
  val down = links.count { it != "up" }
  Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(site.name ?: stringResource(if (site.pool) R.string.fleet_group_no_pool else R.string.sites_no_zone), fontFamily = Mono, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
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
  val target = MachineKey(m.address.takeIf { talos && m.runsTalos }, m.name)
  Surface(onClick = { navigate(target) }, shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, border = if (isSelected(target)) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HealthGlyph(m.rank.health)
        Text(m.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        // "NotReady 5 d" is the status sentence of a machine that is down: it alone takes the failing color.
        val notReady = if (m.ready || m.rebooting != null || m.joining != null) null else stringResource(R.string.fleet_not_ready_for, m.notReadyFor?.let(ObjectFacts::age) ?: "?")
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
      // Why its glyph is red while it answers: the alerts, which its page opens.
      if (m.criticalAlerts.isNotEmpty()) {
        Text(pluralStringResource(R.plurals.fleet_critical_alerts, m.criticalAlerts.size, m.criticalAlerts.joinToString(", ")), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
      Counts(m)
      Usage(m)
      LoadLine(m)
      ShortLines(m)
      // What the kubelet says it runs short of, in its words: it is why the machine needs a look.
      if (m.pressures.isNotEmpty()) Text(m.pressures.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
      m.closed?.let { Text(stringResource(R.string.now_node_closed, ObjectFacts.age(Duration.between(it.since, now)), it.taint), style = MaterialTheme.typography.bodySmall) }
      // A DaemonSet or a static pod that breaks on it: it runs because of the machine, so it is why the machine needs a look.
      if (m.nodePods.isNotEmpty()) Text(stringResource(R.string.fleet_node_pods_failing, m.nodePods.joinToString(", ")), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(
        // How it was installed opens the line as it opens the line under the machine page's headline.
        listOfNotNull(m.talosVersion?.let { "Talos $it" } ?: m.origin?.title?.text() ?: m.kubelet.takeIf { it.isNotEmpty() }, m.address, m.link?.let { stringResource(R.string.fleet_link, it, agoPhrase(m.linkHandshake, now)) }).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = LookoutTheme.colors.textTertiary,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
      )
      if (m.rebooting != null) {
        // It explains why the machine is not ready, its silence and its services.
        Text(rebooting(m.rebooting).text, style = MaterialTheme.typography.bodySmall)
      } else if (m.joining != null) {
        Text(joining(m.joining).text, style = MaterialTheme.typography.bodySmall)
      } else {
        // A machine that is not ready already says so in red: one status sentence a row.
        m.talosError?.let { TalosSilent(it, standsAlone = m.ready) }
        FindingLines(m.findings)
        ServiceChips(m.unhealthyServices)
      }
    }
  }
}

/** The Talos services of a machine that are not healthy, a chip each by its id. */
@Composable
internal fun ServiceChips(services: List<String>) {
  if (services.isEmpty()) return
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    services.forEach { svc ->
      Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          HealthGlyph(Health.WARN, size = 10.dp)
          Text(svc, fontFamily = Mono, style = MaterialTheme.typography.labelMedium)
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
internal fun TalosSilent(why: Txt, standsAlone: Boolean) {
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
  )
}

/**
 * What the machine runs short of, a line each: its disk as Now tells it, and by the metrics store
 * tasks waiting on memory from [NodeUsage.PRESSURE_WARN] and another filesystem from
 * [NodeUsage.FULL_WARN] full. Nothing while all are fine; the machine's Metrics tab holds them over time.
 */
@Composable
private fun ShortLines(m: FleetMachine) {
  m.disk?.let { Text(PressureWords.fill(it).text(), style = MaterialTheme.typography.bodySmall) }
  m.usage?.memoryPressure?.takeIf { it >= NodeUsage.PRESSURE_WARN }?.let { Text(stringResource(R.string.fleet_memory_pressure, it.roundToInt()), style = MaterialTheme.typography.bodySmall) }
  m.otherFull?.let { Text(stringResource(R.string.fleet_disk_full, it.roundToInt()), style = MaterialTheme.typography.bodySmall) }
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

