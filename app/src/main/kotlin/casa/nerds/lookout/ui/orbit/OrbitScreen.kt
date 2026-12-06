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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.painterResource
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
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.SearchKey
import casa.nerds.lookout.navigation.TalosFleetTypesKey
import casa.nerds.lookout.navigation.TalosKey
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant

/**
 * The machines of the cluster, grouped by site (their topology zone): what runs where, what is
 * down, and with Talos the etcd quorum, each machine's version, unhealthy services and KubeSpan
 * link. Trouble sorts first, at both levels.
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

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Text(stringResource(R.string.tab_orbit), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp))
    val s = state as? FleetUiState.Ready
    if (s == null) {
      if (state == FleetUiState.NoCluster) Text(stringResource(R.string.events_no_cluster), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
      return@Column
    }
    PullToRefreshBox(isRefreshing = pulling, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize()) {
      LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(key = "summary") { Summary(s, navigate) }
        s.problem?.let { item(key = "problem") { Text(stringResource(R.string.events_failed, it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } }
        if (s.talos) {
          item(key = "etcd") { EtcdCard(s.etcd) { navigate(EtcdKey(s.etcd?.node)) } }
          item(key = "talos-resources") { TalosResourcesCard { navigate(TalosFleetTypesKey) } }
        }
        if (s.cephOn) item(key = "ceph") { CephCard(s) { navigate(CephKey) } }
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
private fun Summary(s: FleetUiState.Ready, navigate: (NavKey) -> Unit) {
  val sum = s.summary ?: return
  Column(Modifier.padding(horizontal = 4.dp)) {
    Text(
      listOfNotNull(
        stringResource(R.string.fleet_ready, sum.ready, sum.machines),
        sum.sites.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.fleet_sites, it, it) },
        sum.pods?.let { pluralStringResource(R.plurals.fleet_pods, it, it) },
      ).joinToString(" · "),
      style = MaterialTheme.typography.bodyMedium,
      color = if (sum.ready < sum.machines) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val notClean = sum.notClean ?: 0
    val unscheduled = sum.unscheduled ?: 0
    if (notClean > 0 || unscheduled > 0) {
      TextButton(onClick = { navigate(SearchKey("is:failing ")) }, contentPadding = PaddingValues(0.dp)) {
        Text(
          listOfNotNull(
            pluralStringResource(R.plurals.fleet_not_clean, notClean, notClean).takeIf { notClean > 0 },
            pluralStringResource(R.plurals.fleet_unscheduled, unscheduled, unscheduled).takeIf { unscheduled > 0 },
          ).joinToString(" · "),
        )
      }
    }
  }
}

@Composable
private fun EtcdCard(etcd: EtcdLine?, onOpen: () -> Unit) {
  val colors = LookoutTheme.colors
  val text =
    when {
      etcd == null -> stringResource(R.string.machines_etcd_checking)
      etcd.error != null -> stringResource(R.string.fleet_etcd_silent, etcd.error)
      etcd.members == 1 -> stringResource(R.string.fleet_etcd_single)
      else -> stringResource(R.string.fleet_etcd_quorum, etcd.members ?: 0, (etcd.members ?: 0) / 2)
    }
  Surface(onClick = onOpen, enabled = etcd?.members != null, shape = RoundedCornerShape(16.dp), color = colors.machineContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      HealthGlyph(
        when {
          etcd == null -> Health.PENDING
          etcd.error != null -> Health.FAIL
          etcd.members == 1 -> Health.WARN
          else -> Health.OK
        }
      )
      Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.onMachineContainer)
    }
  }
}

/** Ceph runs on the machines' disks: its health and how full it is, opening the Ceph view. */
@Composable
private fun CephCard(s: FleetUiState.Ready, onOpen: () -> Unit) {
  val colors = LookoutTheme.colors
  val ceph = s.ceph
  val text =
    when {
      s.cephError != null -> stringResource(R.string.fleet_ceph_silent, s.cephError)
      ceph == null -> stringResource(R.string.fleet_ceph_checking)
      ceph.fill != null -> stringResource(R.string.fleet_ceph_full, ceph.health, ceph.fill)
      else -> stringResource(R.string.fleet_ceph, ceph.health)
    }
  Surface(onClick = onOpen, shape = RoundedCornerShape(16.dp), color = colors.machineContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      HealthGlyph(
        when {
          s.cephError != null || ceph?.health == "ERR" -> Health.FAIL
          ceph == null -> Health.PENDING
          ceph.warn -> Health.WARN
          else -> Health.OK
        }
      )
      Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.onMachineContainer, modifier = Modifier.weight(1f))
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = colors.onMachineContainer)
    }
  }
}

/** The way to one Talos resource type read on every machine, through the type picker. */
@Composable
private fun TalosResourcesCard(onOpen: () -> Unit) {
  val colors = LookoutTheme.colors
  Surface(onClick = onOpen, shape = RoundedCornerShape(16.dp), color = colors.machineContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(stringResource(R.string.fleet_talos_resources), style = MaterialTheme.typography.bodyMedium, color = colors.onMachineContainer, modifier = Modifier.weight(1f))
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = colors.onMachineContainer)
    }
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
  Surface(onClick = { open = !open }, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HealthGlyph(
          when {
            !m.ready -> Health.FAIL
            m.down || m.failing > 0 -> Health.WARN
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
      Text(
        listOfNotNull(m.talosVersion?.let { "Talos $it" } ?: m.kubelet.takeIf { it.isNotEmpty() }, m.address, m.link?.let { stringResource(R.string.fleet_link, it, agoPhrase(m.linkHandshake, now)) }).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = colors.textTertiary,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
      )
      m.talosError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
      if (m.unhealthyServices.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          m.unhealthyServices.forEach { svc ->
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.errorContainer) {
              Text(svc, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
            }
          }
        }
      }
      if (open) {
        m.troubled.take(12).forEach { p ->
          Surface(onClick = { navigate(ObjectKey("Pod", p.namespace, p.name)) }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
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
              Text(p.status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

/** Pods against the machine's room, the troubled counted apart; then its capacity. */
/** CPU and memory in use against what the machine offers; warns from 85 %. */
@Composable
private fun Usage(m: FleetMachine) {
  val cpu = m.cpuPercent
  val memory = m.memoryPercent
  if (cpu == null && memory == null) return
  val parts =
    listOfNotNull(
      cpu?.let { stringResource(R.string.fleet_usage_cpu, it, m.cpu.orEmpty()) },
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

@Composable
private fun Counts(m: FleetMachine) {
  val colors = LookoutTheme.colors
  Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(
      m.pods?.let { if (m.maxPods != null) "$it/${m.maxPods} pods" else "$it pods" } ?: "– pods",
      fontFamily = Mono,
      style = MaterialTheme.typography.bodyMedium,
    )
    if (m.failing > 0) Text(stringResource(R.string.fleet_failing, m.failing), style = MaterialTheme.typography.bodySmall, color = colors.healthFail)
    if (m.pending > 0) Text(stringResource(R.string.fleet_pending, m.pending), style = MaterialTheme.typography.bodySmall, color = colors.healthPending)
    if (m.degraded > 0) Text(stringResource(R.string.fleet_degraded, m.degraded), style = MaterialTheme.typography.bodySmall, color = colors.healthWarn)
    if (m.usage == null) Text(listOfNotNull(m.cpu, m.memory).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
  }
}

