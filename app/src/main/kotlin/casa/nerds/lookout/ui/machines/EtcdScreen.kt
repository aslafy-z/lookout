package casa.nerds.lookout.ui.machines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.talos.Etcd
import casa.nerds.lookout.talos.EtcdMemberView
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** etcd as each member reports it through the Talos API: quorum, leader, database and raft. */
@Composable
fun EtcdScreen(key: EtcdKey, onBack: () -> Unit) {
  val etcd =
    rememberRead("etcd|${key.node}") {
      val talos = talos()
      val members = talos.etcdMembers(key.node)
      val views =
        coroutineScope {
          members.map { m ->
            async {
              val node = m.address ?: key.node
              runCatching { EtcdMemberView(m, talos.etcdStatus(node), runCatching { talos.etcdAlarms(node) }.getOrDefault(emptyList()), null) }
                .getOrElse { EtcdMemberView(m, null, emptyList(), it.message ?: "unreachable") }
            }
          }.awaitAll()
        }
      Etcd.read(views)
    }

  val (_, pull) = rememberPull(etcd)

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader("etcd", stringResource(R.string.etcd_subtitle), onBack)
    Box(Modifier.weight(1f)) { LoadContent(etcd) { r ->
      LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
          Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
            Text(
              if (r.tolerates == 0) stringResource(R.string.etcd_tolerates_none, r.members.size, r.quorum) else stringResource(R.string.etcd_tolerates, r.members.size, r.quorum, r.tolerates),
              style = MaterialTheme.typography.titleLarge,
            )
            Text(r.leader?.let { stringResource(R.string.etcd_leader, it) } ?: stringResource(R.string.etcd_no_leader), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        if (r.findings.isEmpty()) {
          item { Text(stringResource(R.string.etcd_healthy), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthOk, modifier = Modifier.padding(horizontal = 4.dp)) }
        }
        items(r.findings) { f ->
          Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
              HealthGlyph(Health.WARN)
              Text(f, style = MaterialTheme.typography.bodyMedium)
            }
          }
        }
        items(r.members, key = { it.member.id }) { MemberCard(it, isLeader = it.member.hostname == r.leader) }
      }
    } }
    ActionBar(listOf(PageAction(stringResource(R.string.machines_refresh), ActionRole.READ, onClick = pull)))
  }
}

@Composable
private fun MemberCard(v: EtcdMemberView, isLeader: Boolean) {
  val colors = LookoutTheme.colors
  val s = v.status
  Surface(shape = RoundedCornerShape(24.dp), color = colors.machineContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        HealthGlyph(
          when {
            s == null -> Health.FAIL
            v.alarms.isNotEmpty() || s.errors.isNotEmpty() -> Health.WARN
            else -> Health.OK
          }
        )
        Text(v.member.hostname, fontFamily = Mono, style = MaterialTheme.typography.titleMedium, color = colors.onMachineContainer, modifier = Modifier.weight(1f))
        val role = listOfNotNull(stringResource(R.string.etcd_role_leader).takeIf { isLeader }, stringResource(R.string.etcd_role_learner).takeIf { v.member.isLearner }).joinToString(" · ")
        if (role.isNotEmpty()) Text(role, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
      }
      Text(
        listOfNotNull(v.member.address, "id %x".format(v.member.id), s?.protocolVersion?.takeIf { it.isNotEmpty() }?.let { "etcd $it" }).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (s == null) {
        Text(v.error.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        return@Column
      }
      Text(stringResource(R.string.etcd_db, bytes(s.dbSizeInUse.toDouble()), bytes(s.dbSize.toDouble())), style = MaterialTheme.typography.bodyMedium, color = colors.onMachineContainer)
      if (s.dbSize > 0) LinearProgressIndicator(progress = { (s.dbSizeInUse.toFloat() / s.dbSize).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
      Text(stringResource(R.string.etcd_raft, s.raftTerm, s.raftIndex, s.raftIndex - s.raftAppliedIndex), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      v.alarms.forEach { Text(stringResource(R.string.etcd_alarm, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
  }
}
