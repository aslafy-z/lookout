package casa.nerds.lookout.ui.orbit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono

/**
 * The machines from the Talos API alone, under a line that says Kubernetes is not read:
 * control planes first, each opening its page on its Talos address.
 */
fun LazyListScope.aloneFleet(machines: List<TalosAlone>, navigate: (NavKey) -> Unit) {
  item(key = "alone") { Text(stringResource(R.string.fleet_talos_alone), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
  items(machines, key = { "a-" + it.machine.address }) { m -> AloneRow(m, navigate) }
}

/**
 * One machine as its Talos API tells it: no Node, so no readiness, pods or usage. Its glyph
 * fails while the API is silent, warns on what needs a look, and is a ring until it answered.
 */
@Composable
private fun AloneRow(m: TalosAlone, navigate: (NavKey) -> Unit) {
  val t = m.talos
  val health =
    when {
      t.error != null -> Health.FAIL
      m.trouble -> Health.WARN
      t.version == null -> Health.PENDING
      else -> Health.OK
    }
  Surface(onClick = { navigate(MachineKey(m.machine.address, m.name)) }, shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HealthGlyph(health)
        Text(m.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        val role =
          listOfNotNull(
            m.controlPlane?.let { stringResource(if (it) R.string.fleet_control_plane else R.string.fleet_worker) },
            stringResource(R.string.fleet_etcd_member).takeIf { m.machine.etcdMember == true },
          )
        if (role.isNotEmpty()) Text(role.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      // A control plane that etcd does not list is why the machine needs a look.
      if (m.machine.etcdMember == false && m.controlPlane == true) Text(stringResource(R.string.fleet_not_etcd_member), style = MaterialTheme.typography.bodySmall)
      val load = t.load1
      val level = LoadLevel.of(load, t.cpus)
      if (level != LoadLevel.OK && load != null) {
        Text(stringResource(if (level == LoadLevel.OVERLOADED) R.string.fleet_load_over else R.string.fleet_load_high, "%.1f".format(load), t.cpus), style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
      }
      Text(
        listOfNotNull(t.version?.let { "Talos $it" }, m.machine.address).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = LookoutTheme.colors.textTertiary,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
      )
      t.error?.let { TalosSilent(it, standsAlone = true) }
      FindingLines(m.findings)
      ServiceChips(t.unhealthyServices)
    }
  }
}
