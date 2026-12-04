package casa.nerds.lookout.ui.machines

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.SitesKey
import casa.nerds.lookout.talos.TalosEtcdMember
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MachinesScreen(onOpenSettings: () -> Unit, navigate: (NavKey) -> Unit, onBack: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val viewModel: MachinesViewModel = viewModel { MachinesViewModel(app) }
  val state by viewModel.state.collectAsStateWithLifecycle()

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
      IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back)) }
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.machines_title), style = MaterialTheme.typography.headlineMedium)
        val subtitle = (state as? MachinesUiState.Loaded)?.let { "${it.context} · ${it.machines.size} machines" }
        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (state !is MachinesUiState.NoTalosconfig) {
        TextButton(onClick = { navigate(SitesKey) }) { Text(stringResource(R.string.sites_title)) }
        TextButton(onClick = { viewModel.refresh() }) { Text(stringResource(R.string.machines_refresh)) }
      }
    }
    when (val s = state) {
      MachinesUiState.NoTalosconfig ->
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(stringResource(R.string.machines_no_talosconfig), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
          TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.talos_set_up)) }
        }
      MachinesUiState.Loading ->
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { CircularProgressIndicator() }
      is MachinesUiState.Failed ->
        Text(s.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
      is MachinesUiState.Loaded -> {
        val pulling by viewModel.pulling.collectAsStateWithLifecycle()
        PullToRefreshBox(isRefreshing = pulling, onRefresh = viewModel::refresh, modifier = Modifier.fillMaxSize()) {
          LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.note != null) item { Text(s.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (s.etcd != null || s.etcdPending || s.etcdError != null) item(key = "etcd") { EtcdCard(s.etcd, s.etcdError) { navigate(EtcdKey(s.etcdNode)) } }
            items(s.machines, key = { it.address }) { MachineCard(it) { navigate(MachineKey(it.address.takeIf { a -> a != "endpoint" }, it.name)) } }
          }
        }
      }
    }
  }
}

@Composable
private fun EtcdCard(members: List<TalosEtcdMember>?, error: String?, onOpen: () -> Unit) {
  val colors = LookoutTheme.colors
  Surface(onClick = onOpen, enabled = members != null, shape = RoundedCornerShape(24.dp), color = colors.machineContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      if (error != null) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          HealthGlyph(Health.FAIL)
          Text(stringResource(R.string.machines_etcd_silent), style = MaterialTheme.typography.titleMedium, color = colors.onMachineContainer)
        }
        Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return@Column
      }
      if (members == null) {
        Text(stringResource(R.string.machines_etcd_checking), style = MaterialTheme.typography.titleMedium, color = colors.onMachineContainer)
        return@Column
      }
      Text("etcd · ${members.size} member${if (members.size == 1) "" else "s"}", style = MaterialTheme.typography.titleMedium, color = colors.onMachineContainer)
      Text(
        if (members.size == 1) stringResource(R.string.machines_etcd_single) else stringResource(R.string.machines_etcd_quorum, members.size / 2 + 1, members.size),
        style = MaterialTheme.typography.bodyMedium,
        color = colors.onMachineContainer,
      )
      Text(members.joinToString(" · ") { it.hostname + if (it.isLearner) " (learner)" else "" }, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = colors.onMachineContainer)
    }
  }
}

@Composable
private fun MachineCard(row: MachineRow, onOpen: () -> Unit) {
  val health =
    when {
      row.kubeReady == false || row.unhealthyServices.isNotEmpty() -> Health.WARN
      row.error != null || row.pending -> Health.PENDING
      else -> Health.OK
    }
  Surface(onClick = onOpen, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HealthGlyph(health)
        Text(row.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, color = LookoutTheme.colors.onMachineContainer, modifier = Modifier.weight(1f))
        Text(if (row.controlPlane) "control plane" else "worker", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Text(
        listOfNotNull(row.address, row.talosVersion?.let { "Talos $it" }, row.arch, row.kubeReady?.let { if (it) "Ready" else "NotReady" }).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (row.error != null) Text(row.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      if (row.pending && row.services.isEmpty()) Text(stringResource(R.string.machines_asking), style = MaterialTheme.typography.bodySmall, color = LookoutTheme.colors.textTertiary)
      if (row.services.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
          row.services.forEach { svc ->
            val ok = svc.healthy != false && svc.state in setOf("Running", "Finished")
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
              Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HealthGlyph(if (ok) Health.OK else Health.WARN, size = 8.dp)
                Text(svc.id, style = MaterialTheme.typography.labelMedium)
              }
            }
          }
        }
      }
    }
  }
}
