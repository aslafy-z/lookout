package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.ui.components.AnswerError
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.text.resolve
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Confirmed
import casa.nerds.lookout.data.Proof
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.TalosAfter
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.data.DrainState
import casa.nerds.lookout.data.beforeReboot
import casa.nerds.lookout.data.progress
import casa.nerds.lookout.talos.Etcd
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.Quorum
import casa.nerds.lookout.talos.QuorumVerdict
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.TalosOps
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.rememberNotificationsAsk
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.objects.DrainBlock
import casa.nerds.lookout.ui.objects.DrainFar
import casa.nerds.lookout.ui.objects.Tick
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.components.OnCluster

/**
 * Asks before [op] is sent to the Talos machine named [machine]: names the machine, says what
 * the call does and shows it field by field; the Talos API has no dry run. With [guarded], etcd
 * is read first and again right before the call, which is refused when it would harm etcd, and
 * takes one more tick when the machine goes down with etcd's only member. [drainNode] names
 * the machine's Kubernetes node when a drain can come first: it is offered, on by default, and
 * the call then waits for every evicted pod to be gone. [onSent] gets what the machine answered
 * once it took the call; [onDone] how the drain ended when only the drain ran (with the
 * PodDisruptionBudget that holds what it left, when one does), or null when nothing was sent.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TalosOpSheet(op: TalosOp, machine: String, guarded: Boolean, drainNode: String?, onSent: (Notice) -> Unit, onDone: (Notice?, Ref?) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val cluster = remember { app.clusters.selected.value } ?: return
  val data = remember { app.data(cluster) }
  var allDown by remember { mutableStateOf(false) }
  var drainFirst by remember { mutableStateOf(drainNode != null) }
  var withBare by remember { mutableStateOf(false) }
  val drain = remember { drainNode?.let { data.drain(it) } }
  val drainState by (drain?.state ?: remember { MutableStateFlow(DrainState()) }).collectAsState()
  var job by remember { mutableStateOf<Job?>(null) }
  val running = job?.isActive == true
  // The notification of a reboot, or of the drain before it, comes back here, and leaves once it did.
  DisposableEffect(Unit) {
    val close = if (op is TalosOp.Reboot) app.drains.sheet(cluster.key, machine) else null
    onDispose { close?.invoke() }
  }
  val askNotifications = rememberNotificationsAsk()
  val steps =
    remember {
      TalosOpSteps(
        object : TalosOpDoors {
          override suspend fun unlock(): Proof {
            if ((drain != null && drainFirst) || op is TalosOp.Reboot) askNotifications()
            return requireUnlock(context, context.getString(titleOf(op)), machine, cluster)
          }

          override suspend fun confirmed(proof: Proof, operation: suspend (Confirmed) -> Unit) = data.confirmed(proof, operation)

          override suspend fun check() = data.talosWrites.check(op, machine)

          override suspend fun drain(withBare: Boolean, proof: Confirmed, again: List<String>): Boolean {
            val d = checkNotNull(drain)
            d.run(withBare, proof, again)
            return d.state.value.complete(withBare)
          }

          override suspend fun quorum() = quorum(data, op, machine)

          override suspend fun send(proof: Confirmed): Txt {
            val answer = data.talosWrites.send(op, machine, proof)
            // Followed for as long as it takes, this sheet and the page under it closed or not.
            if (op is TalosOp.Reboot) app.drains.reboot(app.appScope, cluster.key, machine) { data.talosEnd(op)?.let { TalosAfter.told(op, machine, it) } }
            return answer
          }
        },
        guarded,
      )
    }
  val attempt by steps.state.collectAsState()
  val title = stringResource(titleOf(op))
  // The image a reboot installs on its way, when an upgrade waits for one.
  val staged = loaded(if (op is TalosOp.Reboot) remember { data.talosHealth(op.node) } else null).value?.stagedUpgrade

  LaunchedEffect(Unit) { steps.readQuorum() }
  LaunchedEffect(drainFirst, withBare) {
    if (drain == null || !drainFirst || attempt.drainStarted) return@LaunchedEffect
    try {
      drain.check(withBare)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      steps.tell(e)
    }
  }

  // Without an answer from the machine, what was done is the drain, told as it ended; a drain
  // that ended but whose call was not sent is not the change asked for.
  val drained = {
    val a = steps.state.value
    if (a.result == null && a.drainStarted) drain?.state?.value?.beforeReboot(withBare, a.failure?.resolve(context.resources), a.error?.resolve(context.resources), a.stopped) else null
  }
  // A Stop tapped in the frame where the attempt ended by itself changes nothing.
  val stop = { job?.takeIf { it.isActive && steps.stop() }?.cancel() ?: Unit }

  // [again]: the pods the API server held, turned away or refused, asked again once the unlock is given.
  val go = { again: List<String> ->
    job =
      scope.launch {
        try {
          if (drain != null && drainFirst) {
            // Told out of the app once the drain started, and until the machine answered.
            val far = combine(steps.state, drain.state) { a, d -> d.progress(withBare).takeIf { a.drainStarted && !a.unlocking } }
            app.drains.during(cluster.key, drainNode.orEmpty(), far, stop, { drained()?.notice }) { steps.run(true, withBare, allDown, again) }
          } else steps.run(false, withBare, allDown, again)
        } finally {
          // Tells the sheet that the attempt ended: a job's own state is not observed.
          job = null
        }
      }
  }
  // What lasts is only accepted yet.
  val lasts = TalosAfter.lasts(op)
  val close = {
    val sent = attempt.result
    if (sent != null) onSent(if (lasts) ActionNotices.info(sent) else ActionNotices.done(sent))
    else drained().let { onDone(it?.notice, it?.budget) }
  }

  // Once a drain started or the machine answered, the sheet closes with its button only.
  val pinned by rememberUpdatedState(running || attempt.drainStarted || attempt.result != null)
  val sheet = rememberSheetState(confirmValueChange = { it != SheetValue.Hidden || !pinned })
  Sheet(onDismissRequest = { if (!running && !attempt.drainStarted && attempt.result == null) close() }, sheetState = sheet, marked = cluster) {
    // The buttons stay in view under the part that scrolls: a long plan never hides Stop.
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Box(Modifier.weight(1f, fill = false)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          SheetTitle(title)
          OnCluster(cluster)
          Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Selectable { Text(if (op is TalosOp.ServiceRestart) "${op.service} · $machine" else machine, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
                Text(listOfNotNull(stringResource(R.string.talos_debug_target), op.node).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              CopyButton(stringResource(R.string.copy_machine_name)) { machine }
            }
          }
          Text(stringResource(effectOf(op)), style = MaterialTheme.typography.bodyMedium)
          staged?.let { Text(stringResource(R.string.talos_reboot_staged, FleetHealth.installs(it)), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthWarn) }
          if (guarded) {
            when (val v = attempt.verdict) {
              null -> Reading(stringResource(R.string.talos_op_quorum_reading))
              is QuorumVerdict.Safe -> Text(v.reason.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              is QuorumVerdict.NoMargin -> Text(v.reason.text(), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthWarn)
              is QuorumVerdict.Refused -> Text(stringResource(R.string.talos_op_refused, v.reason.text()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
              is QuorumVerdict.WholeCluster -> {
                Text(v.reason.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Tick(stringResource(R.string.talos_op_all_down), allDown, enabled = !running) { allDown = it }
              }
            }
          }
          if (drain != null) {
            Tick(stringResource(R.string.talos_op_drain_first), drainFirst, enabled = !running && !attempt.drainStarted) { drainFirst = it }
            if (drainFirst) {
              Text(stringResource(R.string.talos_op_drain_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              DrainBlock(drainState, withBare, { withBare = it }, started = attempt.drainStarted, running = running) { uid ->
                // A drain under way takes it up without another unlock; an attempt waiting for its unlock takes nothing yet.
                if (!running) go(listOf(uid)) else if (!attempt.unlocking) drain.retry(uid)
              }
            } else {
              Text(stringResource(R.string.talos_op_no_drain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
          val shown = TalosOps.shown(op).text()
          Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
              Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.write_request), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Selectable { Text(shown, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
              }
              CopyButton(stringResource(R.string.copy_request)) { shown }
            }
          }
          Text(stringResource(R.string.talos_op_no_dry_run), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      if (attempt.sending) Text(stringResource(if (op.patient) R.string.talos_op_works else R.string.talos_op_sending), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      attempt.error?.let { AnswerError(it.text()) }
      if (attempt.stopped && !running && attempt.result == null) Text(stringResource(R.string.talos_op_stopped), style = MaterialTheme.typography.bodyMedium)
      attempt.result?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = if (lasts) MaterialTheme.colorScheme.onSurface else LookoutTheme.colors.healthOk) }
      val quorumOk = !guarded || attempt.verdict?.lets(allDown) == true
      val drainOk = drain == null || !drainFirst || drainState.mayRun(withBare)
      when {
        attempt.result != null || attempt.unanswered -> Button(onClick = close, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.drain_close)) }
        running && attempt.drainStarted && !attempt.sending -> {
          DrainFar(drainState, withBare)
          Text(stringResource(R.string.talos_op_stop_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          OutlinedButton(
            onClick = stop,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
          ) {
            Text(stringResource(R.string.drain_stop))
          }
        }
        else -> {
          Button(enabled = !running && quorumOk && drainOk, onClick = { go(emptyList()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(stringResource(if (attempt.drainStarted) R.string.drain_continue else unlockOf(op)))
          }
          TextButton(onClick = close, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text(stringResource(if (attempt.drainStarted) R.string.drain_close else R.string.write_cancel)) }
        }
      }
    }
  }
}

/** What [op] does to etcd: to its quorum, or to its alarms; a read that fails refuses, with why. */
private suspend fun quorum(data: ClusterData, op: TalosOp, machine: String): QuorumVerdict =
  try {
    coroutineScope {
      val own = async { if (op is TalosOp.EtcdAlarmDisarm) null else data.etcdMemberId(op.node) }
      val etcd = data.etcdNow(op.node)
      val member = Quorum.memberOf(etcd.views, op.node, machine, own.await())
      when (op) {
        is TalosOp.EtcdAlarmDisarm -> Etcd.disarming(Etcd.read(etcd))
        is TalosOp.EtcdDefragment -> Etcd.defragmenting(Etcd.read(etcd), member)
        else -> Quorum.verdict(etcd.views, member)
      }
    }
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    QuorumVerdict.Refused(txt(R.string.quorum_unreadable, e.txt()))
  }

private fun titleOf(op: TalosOp) =
  when (op) {
    is TalosOp.ServiceRestart -> R.string.talos_restart_title
    is TalosOp.Reboot -> R.string.talos_reboot_title
    is TalosOp.ForfeitLeadership -> R.string.talos_forfeit_title
    is TalosOp.EtcdDefragment -> R.string.talos_defrag_title
    is TalosOp.EtcdAlarmDisarm -> R.string.talos_disarm_title
  }

private fun effectOf(op: TalosOp) =
  when (op) {
    is TalosOp.ServiceRestart -> R.string.talos_restart_effect
    is TalosOp.Reboot -> R.string.talos_reboot_effect
    is TalosOp.ForfeitLeadership -> R.string.talos_forfeit_effect
    is TalosOp.EtcdDefragment -> R.string.talos_defrag_effect
    is TalosOp.EtcdAlarmDisarm -> R.string.talos_disarm_effect
  }

private fun unlockOf(op: TalosOp) =
  when (op) {
    is TalosOp.ServiceRestart -> R.string.talos_restart_unlock
    is TalosOp.Reboot -> R.string.talos_reboot_unlock
    is TalosOp.ForfeitLeadership -> R.string.talos_forfeit_unlock
    is TalosOp.EtcdDefragment -> R.string.talos_defrag_unlock
    is TalosOp.EtcdAlarmDisarm -> R.string.talos_disarm_unlock
  }
