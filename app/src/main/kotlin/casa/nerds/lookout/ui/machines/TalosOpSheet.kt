package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.resolve
import casa.nerds.lookout.text.txt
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
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.data.DrainState
import casa.nerds.lookout.data.beforeReboot
import casa.nerds.lookout.talos.Quorum
import casa.nerds.lookout.talos.QuorumVerdict
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.TalosOps
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.UnlockException
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.objects.DrainBlock
import casa.nerds.lookout.ui.objects.Tick
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.components.rememberProductionCheck
import casa.nerds.lookout.ui.components.ProductionField
import casa.nerds.lookout.ui.components.OnCluster

/**
 * Asks before [op] is sent to the Talos machine named [machine]: names the machine, says what
 * the call does and shows it field by field; the Talos API has no dry run. With [guarded], etcd
 * is read first and again right before the call, which is refused when it would cost etcd its
 * quorum, and takes one more tick when the machine holds etcd's only member. [drainNode] names
 * the machine's Kubernetes node when a drain can come first: it is offered, on by default, and
 * the call then waits for every evicted pod to be gone. [onDone] gets what the machine answered,
 * or how the drain ended when only the drain ran (with the PodDisruptionBudget that holds what
 * it left, when one does), or null when nothing was sent.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TalosOpSheet(op: TalosOp, machine: String, guarded: Boolean, drainNode: String?, onDone: (Notice?, Ref?) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val cluster = remember { app.clusters.selected.value } ?: return
  val production = rememberProductionCheck(cluster)
  val data = remember { app.data(cluster) }
  var verdict by remember { mutableStateOf<QuorumVerdict?>(null) }
  var allDown by remember { mutableStateOf(false) }
  var drainFirst by remember { mutableStateOf(drainNode != null) }
  var withBare by remember { mutableStateOf(false) }
  val drain = remember { drainNode?.let { data.drain(it) } }
  val drainState by (drain?.state ?: remember { MutableStateFlow(DrainState()) }).collectAsState()
  var job by remember { mutableStateOf<Job?>(null) }
  val running = job?.isActive == true
  var drainStarted by remember { mutableStateOf(false) }
  var sending by remember { mutableStateOf(false) }
  var unlocking by remember { mutableStateOf(false) }
  var result by remember { mutableStateOf<String?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  // The person pressed Stop during the last attempt: told as stopped, not as a failure.
  var stopped by remember { mutableStateOf(false) }
  // What stopped the last attempt with a failure, as it said it: the drain's notice tells it.
  var failure by remember { mutableStateOf<String?>(null) }
  val title = stringResource(titleOf(op))

  LaunchedEffect(Unit) { if (guarded) verdict = quorum(data, op, machine) }
  LaunchedEffect(drainFirst, withBare) {
    if (drain == null || !drainFirst || drainStarted) return@LaunchedEffect
    try {
      drain.check(withBare)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      error = e.message
    }
  }

  // [again]: the pods the API server held, turned away or refused, asked again once the unlock is given; an unlock
  // turned down leaves them, and how the last attempt ended, as they were.
  // Every run waits for the name on a production cluster, a retry or a continue included.
  val go = go@{ again: List<String> ->
    if (!production.passes) return@go
    job =
      scope.launch {
        try {
          // One unlock covers one attempt, the drain and the call together: another attempt asks again.
          unlocking = true
          val proof = requireUnlock(context, title, machine, cluster)
          unlocking = false
          error = null
          failure = null
          stopped = false
          data.confirmed(proof) { confirmed ->
            if (drain != null && drainFirst) {
              drainStarted = true
              drain.run(withBare, confirmed, again)
              if (!drain.state.value.complete(withBare)) {
                error = context.getString(R.string.talos_op_drain_incomplete)
                return@confirmed
              }
            }
            if (guarded) {
              // The drain may have taken minutes: etcd is counted again right before the call.
              val now = quorum(data, op, machine)
              verdict = now
              if (now is QuorumVerdict.Refused || (now is QuorumVerdict.WholeCluster && !allDown)) {
                error = context.getString(R.string.talos_op_quorum_changed)
                return@confirmed
              }
            }
            sending = true
            result = data.talosWrites.send(op, confirmed).resolve(context.resources)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: UnlockException) {
          // After a drain, the sheet still tells how it ended and that the call was not sent.
          if (!drainStarted) error = e.message
        } catch (e: Exception) {
          // Never null: the sheet tells by it that the call was not sent.
          error = e.message ?: e::class.simpleName
          failure = error
        } finally {
          unlocking = false
          sending = false
          job = null
        }
      }
  }
  val close = {
    // Without an answer from the machine, what was done is the drain, told as it ended; a drain
    // that ended but whose call was not sent is not the change asked for.
    val drained = if (result == null && drainStarted) drain?.state?.value?.beforeReboot(withBare, failure, error, stopped) else null
    onDone(result?.let { ActionNotices.done(raw(it)) } ?: drained?.notice, drained?.budget)
  }

  // Once a drain started or the machine answered, the sheet closes with its button only.
  val pinned by rememberUpdatedState(running || drainStarted || result != null)
  val sheet = rememberSheetState(confirmValueChange = { it != SheetValue.Hidden || !pinned })
  Sheet(onDismissRequest = { if (!running && !drainStarted && result == null) close() }, sheetState = sheet, changes = true) {
    // The buttons stay in view under the part that scrolls: a long plan never hides Stop.
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Box(Modifier.weight(1f, fill = false)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(title, style = MaterialTheme.typography.headlineSmall)
          OnCluster(production)
          Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
              Column(Modifier.weight(1f)) {
                Selectable { Text(if (op is TalosOp.ServiceRestart) "${op.service} · $machine" else machine, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
                Text(listOfNotNull(stringResource(R.string.talos_debug_target), op.node).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
              CopyButton(machine) { machine }
            }
          }
          Text(stringResource(effectOf(op)), style = MaterialTheme.typography.bodyMedium)
          if (guarded) {
            when (val v = verdict) {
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
            Tick(stringResource(R.string.talos_op_drain_first), drainFirst, enabled = !running && !drainStarted) { drainFirst = it }
            if (drainFirst) {
              Text(stringResource(R.string.talos_op_drain_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              DrainBlock(drainState, withBare, { withBare = it }, started = drainStarted, running = running) { uid ->
                // A drain under way takes it up without another unlock; an attempt waiting for its unlock takes nothing yet.
                if (!running) go(listOf(uid)) else if (!unlocking) drain.retry(uid)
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
              CopyButton(stringResource(R.string.write_request)) { shown }
            }
          }
          Text(stringResource(R.string.talos_op_no_dry_run), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      if (sending) Text(stringResource(R.string.talos_op_sending), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      error?.let { Selectable { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) } }
      if (stopped && !running && result == null) Text(stringResource(R.string.talos_op_stopped), style = MaterialTheme.typography.bodyMedium)
      result?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthOk) }
      val quorumOk = !guarded || verdict is QuorumVerdict.Safe || verdict is QuorumVerdict.NoMargin || (verdict is QuorumVerdict.WholeCluster && allDown)
      val drainOk = drain == null || !drainFirst || drainState.mayRun(withBare)
      when {
        result != null -> Button(onClick = close, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.drain_close)) }
        running && drainStarted && !sending -> {
          Text(stringResource(R.string.talos_op_stop_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          OutlinedButton(
            onClick = {
              // A Stop tapped in the frame where the attempt ended by itself, while the next one waits for its unlock, or once
              // the reboot is on its way, changes nothing.
              job?.takeIf { it.isActive && !unlocking && !sending }?.let {
                stopped = true
                it.cancel()
              }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
          ) {
            Text(stringResource(R.string.drain_stop))
          }
        }
        else -> {
          ProductionField(production, enabled = !running)
          Button(enabled = !running && quorumOk && drainOk && production.passes, onClick = { go(emptyList()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(stringResource(if (drainStarted) R.string.drain_continue else unlockOf(op)))
          }
          TextButton(onClick = close, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text(stringResource(if (drainStarted) R.string.drain_close else R.string.write_cancel)) }
        }
      }
    }
  }
}

/** What stopping the etcd member of the machine does to quorum; a read that fails refuses, with why. */
private suspend fun quorum(data: ClusterData, op: TalosOp, machine: String): QuorumVerdict =
  try {
    val members = data.etcdNow(op.node)
    Quorum.verdict(members, Quorum.memberOf(members, op.node, machine))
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
  }

private fun effectOf(op: TalosOp) =
  when (op) {
    is TalosOp.ServiceRestart -> R.string.talos_restart_effect
    is TalosOp.Reboot -> R.string.talos_reboot_effect
    is TalosOp.ForfeitLeadership -> R.string.talos_forfeit_effect
  }

private fun unlockOf(op: TalosOp) =
  when (op) {
    is TalosOp.ServiceRestart -> R.string.talos_restart_unlock
    is TalosOp.Reboot -> R.string.talos_reboot_unlock
    is TalosOp.ForfeitLeadership -> R.string.talos_forfeit_unlock
  }
