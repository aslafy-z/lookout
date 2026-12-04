package casa.nerds.lookout.ui.machines

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.talos.CosiType
import casa.nerds.lookout.talos.DiskSpec
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.talos.TalosNodeInfo
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.MetricsPanel
import casa.nerds.lookout.ui.components.hasMetrics
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.rememberLoad
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

private data class MachineView(val info: TalosNodeInfo, val disks: List<DiskSpec>, val disksError: String?)

@Composable
fun MachineScreen(key: MachineKey, onBack: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val talos = { TalosClient(app.talos.context.value ?: error("No talosconfig imported")) }
  val vm =
    rememberLoad("machine-$key") {
      val client = talos()
      val info = client.node(key.node)
      val disks = runCatching { client.list(CosiType.DISKS, key.node).map { it.spec(DiskSpec.serializer()) }.filter { it.physical } }
      MachineView(info, disks.getOrDefault(emptyList()), disks.exceptionOrNull()?.message)
    }
  var dmesg by rememberSaveable { mutableStateOf(false) }
  // Node metrics are keyed by the Kubernetes node name, which Talos sets to the hostname.
  val metrics = hasMetrics() && app.clusters.selected.value != null
  BackHandler(enabled = dmesg) { dmesg = false }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(key.name, key.node ?: stringResource(R.string.machine_endpoint), onBack)
    LoadContent(vm) { v ->
      if (dmesg) {
        Dmesg(key) { dmesg = false }
        return@LoadContent
      }
      LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
          Surface(shape = RoundedCornerShape(24.dp), color = LookoutTheme.colors.machineContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(stringResource(R.string.machine_talos, v.info.version.orEmpty()), style = MaterialTheme.typography.titleLarge, color = LookoutTheme.colors.onMachineContainer)
              Text(listOfNotNull(v.info.arch, v.info.platform, if (v.info.runsEtcd) stringResource(R.string.machine_control_plane) else stringResource(R.string.machine_worker)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.onMachineContainer)
            }
          }
        }
        item { TextButton(onClick = { dmesg = true }) { Text(stringResource(R.string.machine_dmesg)) } }
        if (metrics) item { MetricsPanel("node-${key.name}", Prom.nodeCpu(key.name), Prom.nodeMemory(key.name)) }
        item { Text(stringResource(R.string.machine_services), style = MaterialTheme.typography.titleSmall) }
        items(v.info.services, key = { "svc-" + it.id }) { s ->
          val ok = s.healthy != false && s.state in setOf("Running", "Finished")
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            HealthGlyph(if (ok) Health.OK else Health.WARN)
            Column(Modifier.weight(1f)) {
              Text(s.id, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
              if (s.lastMessage.isNotEmpty()) Text(s.lastMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            Text(s.state, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        item { Text(stringResource(R.string.machine_disks), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
        if (v.disksError != null) item { Text(v.disksError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (v.disks.isEmpty() && v.disksError == null) item { Text(stringResource(R.string.machine_no_disks), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
        items(v.disks, key = { "disk-" + it.devPath }) { d ->
          Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
              Text("${d.devPath.removePrefix("/dev/")} · ${d.prettySize}", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
              Text(listOfNotNull(d.model, d.transport, if (d.rotational) "HDD" else "SSD").joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
        item { Text(stringResource(R.string.machine_smart_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
      }
    }
  }
}

@Composable
private fun Dmesg(key: MachineKey, onClose: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val vm = rememberLoad("dmesg-$key") { TalosClient(app.talos.context.value ?: error("No talosconfig imported")).dmesg(key.node) }
  Column {
    TextButton(onClick = onClose) { Text(stringResource(R.string.machine_back_to_machine)) }
    LoadContent(vm) { lines ->
      LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        items(lines.size) { i ->
          Text(lines[i], fontFamily = Mono, style = MaterialTheme.typography.bodySmall, modifier = Modifier.horizontalScroll(rememberScrollState()))
        }
      }
    }
  }
}
