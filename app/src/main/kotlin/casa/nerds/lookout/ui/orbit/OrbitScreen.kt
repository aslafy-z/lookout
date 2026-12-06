package casa.nerds.lookout.ui.orbit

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
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.FleetMachine
import casa.nerds.lookout.kube.FleetSite
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.PodState
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.navigation.TalosFleetTypesKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.agoPhrase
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
    Text(stringResource(R.string.tab_orbit), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp))
    val s = state as? FleetUiState.Ready
    if (s == null) {
      if (state == FleetUiState.NoCluster) Text(stringResource(R.string.events_no_cluster), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
      return@Column
    }
    PullToRefreshBox(isRefreshing = pulling, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
      LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!s.noNodeAccess) item(key = "summary") { Summary(s) }
        if (s.findings.isNotEmpty()) item(key = "health") { FindingLines(s.findings, Modifier.padding(horizontal = 4.dp), selectable = true) }
        s.problem?.let { item(key = "problem") { Text(stringResource(R.string.events_failed, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
        if (links.isNotEmpty() || s.talos) item(key = "links") { Links(links, s.talos, navigate) }
        if (s.noNodeAccess) item(key = "no-node-access") { Text(stringResource(R.string.fleet_no_node_access), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
        val machines = s.machines
        if (machines == null) {
          // The problem line above already says why nothing is shown; "reading" only while it is.
          if (s.problem == null) item(key = "loading") { Text(stringResource(R.string.fleet_loading), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
          val sites = casa.nerds.lookout.kube.Fleet.sites(machines)
          sites.forEach { site ->
            // One group with no zone has nothing to tell apart; with Talos the header still carries the KubeSpan links.
            if (sites.size > 1 || site.zone != null || s.talos) item(key = "site-${site.zone}") { SiteHeader(site, s.talos) }
            items(site.machines, key = { "m-" + it.name }) { m -> MachineRow(m, s.talos, navigate) }
          }
        }
        s.usageSource?.takeIf { s.machines != null }?.let { source ->
          item(key = "usage-source") { Text(stringResource(R.string.fleet_usage_source, source), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp)) }
        }
        // A Talos cluster without a talosconfig: say what pairing one adds.
        if (!s.talos && talosDetected) {
          item(key = "pair") { TextButton(onClick = { navigate(TalosKey) }) { Text(stringResource(R.string.fleet_pair_talos)) } }
        }
      }
    }
  }
}

@Composable
private fun Summary(s: FleetUiState.Ready) {
  val sum = s.summary ?: return
  Text(
    listOfNotNull(stringResource(R.string.fleet_ready, sum.ready, sum.machines), sum.sites.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.fleet_sites, it, it) }).joinToString(" · "),
    style = MaterialTheme.typography.bodyMedium,
    color = if (sum.ready < sum.machines) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 4.dp),
  )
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
  Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(site.zone ?: stringResource(R.string.sites_no_zone), fontFamily = Mono, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
    if (talos && links.isNotEmpty()) {
      Text(
        if (down == 0) stringResource(R.string.fleet_links_up) else pluralStringResource(R.plurals.fleet_links_down, down, down),
        style = MaterialTheme.typography.labelMedium,
        color = if (down == 0) MaterialTheme.colorScheme.onSurfaceVariant else LookoutTheme.colors.healthWarn,
      )
    }
  }
}

/** One machine: what it is and how it is on two lines; tapped, its troubled pods and where to go next. */
@Composable
private fun MachineRow(m: FleetMachine, talos: Boolean, navigate: (NavKey) -> Unit) {
  var open by rememberSaveable(m.name) { mutableStateOf(false) }
  val colors = LookoutTheme.colors
  val now = Instant.now()
  Surface(onClick = { open = !open }, shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HealthGlyph(
          when {
            !m.ready -> Health.FAIL
            m.down || m.failing > 0 || m.load != LoadLevel.OK -> Health.WARN
            m.pending > 0 -> Health.PENDING
            else -> Health.OK
          }
        )
        Text(m.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, color = colors.onMachineContainer, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(
          listOfNotNull(
            if (m.ready) null else stringResource(R.string.fleet_not_ready_for, m.notReadyFor?.let(ObjectFacts::age) ?: "?"),
            stringResource(R.string.fleet_cordoned).takeIf { m.cordoned },
            stringResource(if (m.controlPlane) R.string.fleet_control_plane else R.string.fleet_worker),
          ).joinToString(" · "),
          style = MaterialTheme.typography.labelMedium,
          color = if (!m.ready || m.cordoned) colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Counts(m)
      Usage(m)
      LoadLine(m)
      Text(
        listOfNotNull(m.talosVersion?.let { "Talos $it" } ?: m.kubelet.takeIf { it.isNotEmpty() }, m.address, m.link?.let { stringResource(R.string.fleet_link, it, agoPhrase(m.linkHandshake, now)) }).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = colors.textTertiary,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
      )
      m.talosError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
      FindingLines(m.findings)
      if (m.unhealthyServices.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          m.unhealthyServices.forEach { svc ->
            Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.errorContainer) {
              Text(svc, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
            }
          }
        }
      }
      if (open) {
        m.troubled.take(12).forEach { p ->
          Surface(onClick = { navigate(ObjectKey("Pod", p.namespace, p.name)) }, shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
              HealthGlyph(
                when (p.state) {
                  PodState.FAIL -> Health.FAIL
                  PodState.PENDING -> Health.PENDING
                  else -> Health.WARN
                },
                size = 10.dp,
              )
              Text(p.name, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
              Text(p.shownStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          if (talos && m.runsTalos) TextButton(onClick = { navigate(MachineKey(m.address, m.name)) }) { Text(stringResource(R.string.orbit_machine)) }
          TextButton(onClick = { navigate(ObjectKey("Node", null, m.name)) }) { Text(stringResource(R.string.orbit_node)) }
          TextButton(onClick = { navigate(SearchKey("on:${m.name} ")) }) { Text(stringResource(R.string.fleet_all_pods)) }
        }
      }
    }
  }
}

/** CPU and memory in use against what the machine offers; warns from 85 %. */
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
  val high = (cpu ?: 0) >= USAGE_WARN || (memory ?: 0) >= USAGE_WARN
  Text(
    parts.joinToString(" · "),
    style = MaterialTheme.typography.bodySmall,
    color = if (high) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    softWrap = false,
    overflow = TextOverflow.Ellipsis,
  )
}

private const val USAGE_WARN = 85

/** The load of a machine with more to run than its CPUs take; nothing while the load is fine. */
@Composable
private fun LoadLine(m: FleetMachine) {
  val level = m.load
  val load = m.load1
  if (level == LoadLevel.OK || load == null) return
  val over = level == LoadLevel.OVERLOADED
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    HealthGlyph(if (over) Health.FAIL else Health.WARN, size = 10.dp)
    Text(
      stringResource(if (over) R.string.fleet_load_over else R.string.fleet_load_high, "%.1f".format(load), m.cpus),
      style = MaterialTheme.typography.bodySmall,
      color = if (over) LookoutTheme.colors.healthFail else LookoutTheme.colors.healthWarn,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

/** Pods against the machine's room, the troubled counted apart; then its capacity. */
@Composable
private fun Counts(m: FleetMachine) {
  val colors = LookoutTheme.colors
  Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(
      m.pods?.let { if (m.maxPods != null) stringResource(R.string.fleet_pods_of, it, m.maxPods) else pluralStringResource(R.plurals.fleet_pods, it, it) } ?: stringResource(R.string.fleet_pods_unknown),
      fontFamily = Mono,
      style = MaterialTheme.typography.bodyMedium,
    )
    if (m.failing > 0) Text(stringResource(R.string.fleet_failing, m.failing), style = MaterialTheme.typography.bodySmall, color = colors.healthFail)
    if (m.pending > 0) Text(stringResource(R.string.fleet_pending, m.pending), style = MaterialTheme.typography.bodySmall, color = colors.healthPending)
    if (m.degraded > 0) Text(stringResource(R.string.fleet_degraded, m.degraded), style = MaterialTheme.typography.bodySmall, color = colors.healthWarn)
    if (m.usage == null) Text(listOfNotNull(m.cpu?.text(), m.memory).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
  }
}

