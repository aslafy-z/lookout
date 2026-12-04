package casa.nerds.lookout.ui.machines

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.talos.CosiType
import casa.nerds.lookout.talos.KubeSpanPeerSpec
import casa.nerds.lookout.talos.MemberSpec
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.rememberLoad
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant

private data class SiteMachine(val name: String, val address: String?, val ready: Boolean?, val peer: KubeSpanPeerSpec?)

private data class SitesView(val sites: Map<String, List<SiteMachine>>, val seenFrom: String, val kubeSpan: Boolean)

/**
 * Machines grouped by their topology zone, with the KubeSpan link each one has to the
 * machine the Talos API answers from.
 */
@Composable
fun SitesScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val vm =
    rememberLoad("sites") {
      val talos = TalosClient(app.talos.context.value ?: error("No talosconfig imported"))
      val members = talos.list(CosiType.MEMBERS, null).map { it.spec(MemberSpec.serializer()) }
      val peers = runCatching { talos.list(CosiType.KUBESPAN_PEERS, null).map { it.spec(KubeSpanPeerSpec.serializer()) } }.getOrDefault(emptyList())
      val nodes = runCatching { app.currentKube()?.second?.listNodes()?.items.orEmpty().filter { it.runsTalos } }.getOrDefault(emptyList())
      val zoneOf = nodes.associate { it.metadata.name to (it.metadata.labels["topology.kubernetes.io/zone"] ?: "") }
      val readyOf = nodes.associate { it.metadata.name to it.isReady }
      val machines =
        members.map { m ->
          SiteMachine(m.hostname, m.addresses.firstOrNull { !it.contains(':') }, readyOf[m.hostname], peers.firstOrNull { it.label == m.hostname })
        }
      val seenFrom = members.firstOrNull { m -> peers.none { it.label == m.hostname } }?.hostname ?: "endpoint"
      SitesView(machines.groupBy { zoneOf[it.name].orEmpty() }.toSortedMap(), seenFrom, peers.isNotEmpty())
    }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader(stringResource(R.string.sites_title), stringResource(R.string.sites_subtitle), onBack)
    LoadContent(vm) { v ->
      val now = Instant.now()
      LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
          Text(
            if (v.kubeSpan) stringResource(R.string.sites_seen_from, v.seenFrom) else stringResource(R.string.sites_no_kubespan),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        v.sites.forEach { (zone, machines) ->
          item(key = "zone-$zone") {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
              Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(zone.ifEmpty { stringResource(R.string.sites_no_zone) }, fontFamily = Mono, style = MaterialTheme.typography.titleSmall)
                machines.forEach { m ->
                  Surface(
                    onClick = { navigate(MachineKey(m.address, m.name)) },
                    enabled = m.address != null,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                  ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                      val linkUp = m.peer?.state == "up"
                      HealthGlyph(
                        when {
                          m.ready == false || (m.peer != null && !linkUp) -> Health.WARN
                          m.peer == null && v.kubeSpan && m.name != v.seenFrom -> Health.PENDING
                          else -> Health.OK
                        }
                      )
                      Column(Modifier.weight(1f)) {
                        Text(m.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.onMachineContainer)
                        val link =
                          when {
                            m.name == v.seenFrom -> stringResource(R.string.sites_this_machine)
                            m.peer == null -> stringResource(R.string.sites_no_link)
                            else -> stringResource(R.string.sites_link, m.peer.state, agoPhrase(m.peer.lastHandshakeTime?.let { runCatching { Instant.parse(it) }.getOrNull() }, now), gb(m.peer.receiveBytes))
                          }
                        Text(link, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

private fun gb(bytes: Long) = "%.0f GB".format(bytes / 1e9)
