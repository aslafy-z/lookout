package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.components.rememberTalosReadOff
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.talos.talosCall
import casa.nerds.lookout.ui.components.text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.talos.TalosOp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.navigation.EtcdKey
import casa.nerds.lookout.navigation.MachineKey
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.foundation.layout.heightIn
import casa.nerds.lookout.talos.Etcd
import casa.nerds.lookout.talos.EtcdMemberView
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.bytes
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.integrations.Views
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.theme.Corners

/** etcd as each member reports it through the Talos API: quorum, leader, database and raft. */
@Composable
fun EtcdScreen(key: EtcdKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val nodes = loaded(rememberClusterData()?.nodes).value
  val node = remember(key, nodes) { Views.etcdNow(key.node, nodes) }
  val etcd = rememberRead("etcd|$node") { Etcd.read(talosCall { talos().etcdViews(node) }) }

  val pull = rememberPull(etcd)
  val app = LocalContext.current.applicationContext as LookoutApplication
  // A change through the Talos API is off on a read-only cluster or offline; the machines may answer when Kubernetes does not.
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val off = rememberActionsOff(talos = true)
  val readOnly = off != null
  val reading = loaded(etcd).value
  val leader = reading?.let { r -> r.members.firstOrNull { it.member.hostname == r.leader } }
  val voters = reading?.members.orEmpty().count { !it.member.isLearner }
  var asked by remember { mutableStateOf<Asked?>(null) }
  var notice by remember { mutableStateOf<Notice?>(null) }
  // A snapshot changes nothing: only a phone offline turns it off, the read-only switch does not.
  val snapshotOff = rememberTalosReadOff()
  // Members that answered can stream their database; the leader's comes first.
  val sources = reading?.members.orEmpty().filter { it.status != null && !it.member.isLearner }.sortedByDescending { it.member.hostname == reading?.leader }.map { SnapshotSource(it.member.hostname, it.member.address ?: node, it.status?.dbSize?.takeIf { size -> size > 0 }) }
  var snapshot by remember { mutableStateOf(false) }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    ScreenHeader("etcd", selected?.let { clusterName(it) }, onBack, subtitleIsData = true)
    Box(Modifier.weight(1f)) { LoadContent(etcd, navigate, talos = true) { r ->
      LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
          Selectable(Modifier.padding(horizontal = 4.dp, vertical = 4.dp)) {
            Column {
              Text(
                if (r.tolerates == 0) stringResource(R.string.etcd_tolerates_none, r.members.size, r.quorum) else stringResource(R.string.etcd_tolerates, r.members.size, r.quorum, r.tolerates),
                style = MaterialTheme.typography.titleLarge,
              )
              Text(r.leader?.let { stringResource(R.string.etcd_leader, it) } ?: stringResource(R.string.etcd_no_leader), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
        // Without a leader etcd lists no member: the cards are the control planes, each as its own member says.
        if (!r.listed) item { Text(stringResource(R.string.etcd_unlisted), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 4.dp)) }
        if (r.findings.isEmpty()) {
          item { Text(stringResource(R.string.etcd_healthy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
        }
        items(r.findings) { f ->
          Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
              HealthGlyph(Health.WARN)
              Selectable { Text(f.text(), style = MaterialTheme.typography.bodyMedium) }
            }
          }
        }
        // A member that did not say its id has none: its address tells it apart.
        items(r.members, key = { "${it.member.id}|${it.member.address}|${it.member.hostname}" }) { v -> MemberCard(v, isLeader = v.member.hostname == r.leader, defragment = { asked = Asked(TalosOp.EtcdDefragment(v.member.address ?: node), v.member.hostname) }.takeIf { Etcd.defragments(r, v) }, changes = !readOnly) { navigate(MachineKey(v.member.address, v.member.hostname)) } }
      }
    } }
    ActionBar(
      listOfNotNull(
        PageAction(stringResource(R.string.machines_refresh), ActionRole.READ, onClick = pull),
        PageAction(stringResource(R.string.etcd_snapshot_action), ActionRole.READ, enabled = snapshotOff == null && sources.isNotEmpty()) { snapshot = true },
        // etcd keeps one list of alarms: any member that answers clears it.
        reading?.takeIf(Etcd::disarms)?.let { r ->
          val to = leader ?: r.members.firstOrNull { it.status != null }
          PageAction(stringResource(R.string.talos_disarm), ActionRole.CHANGE, enabled = !readOnly && to != null) { to?.let { asked = Asked(TalosOp.EtcdAlarmDisarm(it.member.address ?: node), it.member.hostname) } }
        },
        // Sent to the leader's own machine: only the leader can give the leadership away.
        PageAction(stringResource(R.string.talos_forfeit), ActionRole.CHANGE, enabled = !readOnly && leader != null && voters > 1) {
          leader?.let { asked = Asked(TalosOp.ForfeitLeadership(it.member.address ?: node), it.member.hostname) }
        },
      ),
      reason =
        when {
          // Offline outranks read-only: it turns off the snapshot too, which read-only leaves on.
          snapshotOff != null -> snapshotOff.reason()
          off != null -> off.reason()
          reading == null -> null
          voters <= 1 -> stringResource(R.string.talos_forfeit_alone)
          leader == null -> stringResource(R.string.talos_forfeit_no_leader)
          else -> null
        },
      notice = notice,
    )
  }
  if (snapshot && sources.isNotEmpty()) {
    EtcdSnapshotSheet(remember { sources }, 0) { told ->
      snapshot = false
      told?.let { notice = it }
    }
  }
  asked?.let { a ->
    TalosOpSheet(
      a.op,
      a.machine,
      guarded = a.op is TalosOp.EtcdDefragment || a.op is TalosOp.EtcdAlarmDisarm,
      drainNode = null,
      onSent = {
        asked = null
        notice = it
      },
    ) { _, _ ->
      asked = null
    }
  }
}

/** A change to etcd asked of the member on [machine]. */
private class Asked(val op: TalosOp, val machine: String)

@Composable
private fun MemberCard(v: EtcdMemberView, isLeader: Boolean, defragment: (() -> Unit)?, changes: Boolean, onMachine: () -> Unit) {
  val s = v.status
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HealthGlyph(
          when {
            s == null -> Health.FAIL
            v.alarms.isNotEmpty() || s.troubles.isNotEmpty() -> Health.WARN
            else -> Health.OK
          }
        )
        Selectable(Modifier.weight(1f)) { Text(v.member.hostname, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
        val role = listOfNotNull(stringResource(R.string.etcd_role_leader).takeIf { isLeader }, stringResource(R.string.etcd_role_learner).takeIf { v.member.isLearner }).joinToString(" · ")
        if (role.isNotEmpty()) Text(role, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      // What the member reports selects as one block, under its name and its role.
      Selectable {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            listOfNotNull(v.member.address, v.member.id.takeIf { it != 0L }?.let { "id %x".format(it) }, s?.protocolVersion?.takeIf { it.isNotEmpty() }?.let { "etcd $it" }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (s == null) {
            Text(v.error?.text().orEmpty(), style = MaterialTheme.typography.bodySmall)
            return@Column
          }
          Text(stringResource(R.string.etcd_db, bytes(s.dbSizeInUse.toDouble()), bytes(s.dbSize.toDouble())), style = MaterialTheme.typography.bodyMedium)
          if (s.dbSize > 0) ProgressBar({ s.dbSizeInUse.toFloat() / s.dbSize })
          Text(stringResource(R.string.etcd_raft, s.raftTerm, s.raftIndex, s.raftIndex - s.raftAppliedIndex), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          v.alarms.forEach { Text(stringResource(R.string.etcd_alarm, it), style = MaterialTheme.typography.bodySmall) }
        }
      }
      // A shortcut of the card: the member's machine, by the address its `node` header reaches.
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onMachine, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.etcd_machine)) }
        defragment?.let { TextButton(onClick = it, enabled = changes, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.talos_defrag)) } }
      }
    }
  }
}
