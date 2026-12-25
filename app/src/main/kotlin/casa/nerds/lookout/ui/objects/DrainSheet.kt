package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.ui.components.AnswerError
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.Reading
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import casa.nerds.lookout.ui.components.FilledTonalButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.DrainOutcome
import casa.nerds.lookout.data.DrainState
import casa.nerds.lookout.data.DrainStep
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.NodeDrain
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.heldBy
import casa.nerds.lookout.data.outcome
import casa.nerds.lookout.data.progress
import casa.nerds.lookout.data.rows
import casa.nerds.lookout.data.stopping
import casa.nerds.lookout.kube.Drain
import casa.nerds.lookout.kube.DrainFate
import casa.nerds.lookout.kube.DrainPod
import casa.nerds.lookout.kube.Nowhere
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.UnlockException
import casa.nerds.lookout.ui.components.rememberNotificationsAsk
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.oidc.SignInFirst
import casa.nerds.lookout.ui.oidc.rememberSignIn
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.components.OnCluster
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.rememberNow
import casa.nerds.lookout.ui.components.SheetTitle

/**
 * Drains [node] as `kubectl drain` does. The sheet opens on the plan: the cordon, each pod to
 * evict with what goes with it, the pods left alone and why, and the PodDisruptionBudgets in
 * the way. The cordon and every eviction pass a server-side dry run, then the screen lock is
 * asked once and the evictions go one after the other, each pod with its own line, until a
 * re-read of the node no longer finds them. [onDone] gets how the drain ended once something
 * was sent, or null.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrainSheet(node: String, onDone: (DrainOutcome?) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val cluster = remember { app.clusters.selected.value } ?: return
  val drain = remember { app.data(cluster).drain(node) }
  val state by drain.state.collectAsStateWithLifecycle()
  var withBare by remember { mutableStateOf(false) }
  var job by remember { mutableStateOf<Job?>(null) }
  val running = job?.isActive == true
  // Its notification comes back here, and leaves once it did.
  DisposableEffect(Unit) {
    val close = app.drains.sheet(cluster.key, node)
    onDispose(close)
  }
  var started by remember { mutableStateOf(false) }
  var stopped by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf<String?>(null) }
  var unlocking by remember { mutableStateOf(false) }
  val title = stringResource(R.string.drain_title, node)
  val askNotifications = rememberNotificationsAsk()

  // Counts the checks: one that a sign-in stopped is made again after it.
  var checks by remember { mutableIntStateOf(0) }
  val signIn = rememberSignIn(cluster) {
    error = null
    if (!started) checks++
  }

  LaunchedEffect(withBare, checks) {
    try {
      drain.check(withBare)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      error = e.message
    }
  }

  // A Stop tapped in the frame where the run ended by itself, or while the next run waits for its unlock, changes nothing.
  val stop = {
    job?.takeIf { it.isActive && !unlocking }?.let {
      stopped = true
      it.cancel()
    }
    Unit
  }
  val close = { onDone(if (started) state.outcome(withBare, error, stopped = stopped) else null) }
  // [again]: the pods the API server held, turned away or refused, asked again once the unlock is given; an unlock
  // turned down leaves them, and how the last run ended, as they were.
  val go = { again: List<String> ->
    job =
      scope.launch {
        try {
          // Each run is an operation of its own: going on after Stop asks for the unlock again.
          unlocking = true
          askNotifications()
          val proof = requireUnlock(context, title, "", cluster)
          unlocking = false
          error = null
          stopped = false
          started = true
          app.drains.during(cluster.key, node, drain.state.map { it.progress(withBare) }, stop, { said -> drain.state.value.outcome(withBare, said).notice }) { drain.run(withBare, proof, again) }
        } catch (e: CancellationException) {
          throw e
        } catch (e: UnlockException) {
          // An unlock turned down after a run sent nothing more: the sheet still tells how that run ended.
          if (!started) error = e.message
        } catch (e: Exception) {
          error = e.message
        } finally {
          unlocking = false
          job = null
        }
      }
  }

  val outcome = state.outcome(withBare, error, stopped = stopped)
  // Once the drain ended held, a notice under the plan says why and retries: the rows keep their budget line.
  val heldTold = started && !running && !stopped && outcome.kind == DrainOutcome.Kind.HELD

  // Once something was sent the sheet closes with its button only: a swipe through the list would hide what was held and what is left.
  val pinned by rememberUpdatedState(running || started)
  val sheet = rememberSheetState(confirmValueChange = { it != SheetValue.Hidden || !pinned })
  Sheet(onDismissRequest = { if (!running && !started) close() }, sheetState = sheet, marked = cluster) {
    // The buttons stay in view under the part that scrolls: a long plan never hides Stop.
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Box(Modifier.weight(1f, fill = false)) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Selectable { SheetTitle(title) }
          OnCluster(cluster)
          Text(stringResource(R.string.drain_effect), style = MaterialTheme.typography.bodyMedium)
          Details(listOf(stringResource(R.string.drain_effect_detail)))
          DrainBlock(state, withBare, { withBare = it }, started, running, heldTold) { uid ->
            // A run under way takes it up without another unlock; one waiting for its unlock takes nothing yet.
            if (!running) go(listOf(uid)) else if (!unlocking) drain.retry(uid)
          }
          if (!started) DrainRequests(state, withBare)
        }
      }
      if (signIn == null || running) error?.let { AnswerError(it) }
      val waiting = state.plan?.targets(withBare).orEmpty().any { state.step(it) == DrainStep.WAITING }
      when {
        running && started -> {
          DrainFar(state, withBare)
          Text(stringResource(R.string.drain_stop_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          OutlinedButton(
            onClick = stop,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
          ) {
            Text(stringResource(R.string.drain_stop))
          }
        }
        !started -> {
          if (signIn != null) SignInFirst(signIn)
          else Button(enabled = !running && state.mayRun(withBare) && !(state.plan?.cordoned == true && state.plan?.targets(withBare)?.isEmpty() == true), onClick = { go(emptyList()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.drain_unlock)) }
          TextButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
        }
        else -> {
          // What a budget holds is a turn-down with its reason and when to drain again, not a failure: Retry asks for each held pod again.
          if (heldTold) {
            val held = state.plan?.targets(withBare).orEmpty().filter { state.step(it) == DrainStep.BLOCKED }.map { it.uid }
            NoticeView(outcome.notice.copy(scope = Scope.OPERATION), fixes = mapOf(Fix.RETRY to { go(held) }))
          } else {
            Text(
              stringResource(if (state.complete(withBare)) R.string.drain_complete else if (stopped) R.string.drain_stopped else R.string.drain_incomplete),
              style = MaterialTheme.typography.bodyMedium,
            )
          }
          if (signIn != null && !state.complete(withBare)) SignInFirst(signIn)
          else if (waiting) Button(onClick = { go(emptyList()) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.drain_continue)) }
          TextButton(onClick = close, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.drain_close)) }
        }
      }
    }
  }
}

/**
 * The plan of a drain and, once [started], how far each pod is: the cordon, the pods to evict,
 * the ones without a controller with the choice [withBare] to evict them too, and the ones left
 * on the node. [onRetry] asks again for a pod the API server held, turned away or refused. With [heldTold],
 * a notice says what holds the drain: a held pod's row keeps its budget, not the server's words.
 */
@Composable
fun DrainBlock(state: DrainState, withBare: Boolean, onWithBare: (Boolean) -> Unit, started: Boolean, running: Boolean, heldTold: Boolean = false, onRetry: (String) -> Unit) {
  val plan = state.plan
  if (plan == null) {
    Reading(stringResource(R.string.drain_reading))
    return
  }
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    StepRow(
      when {
        state.cordonRefused != null -> Health.FAIL
        state.cordoned -> Health.OK
        else -> Health.PENDING
      },
      stringResource(if (plan.cordoned) R.string.drain_cordoned_already else if (state.cordoned) R.string.drain_cordoned else R.string.drain_cordon),
      state.cordonRefused,
    )
    // Asked of a kubelet that does not answer: accepted, never done. A look, as the node may come back.
    if (plan.silent && plan.targets(withBare).isNotEmpty()) Text(stringResource(R.string.drain_silent), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthWarn)
    val evict = plan.pods.filter { it.fate == DrainFate.EVICT }
    // They have nowhere else to run. A look, the drain stays possible.
    plan.stranded?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthWarn) }
    if (!started && plan.interrupted > 0) Text(pluralStringResource(R.plurals.drain_interrupts, plan.interrupted, plan.interrupted), style = MaterialTheme.typography.bodyMedium)
    if (!started && plan.failingJobs > 0) {
      Text(pluralStringResource(R.plurals.drain_fails_jobs, plan.failingJobs, plan.failingJobs), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthWarn)
    }
    if (!started) state.noRoom?.let { Text(it.words.text(), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthWarn) }
    val bare = plan.pods.filter { it.fate == DrainFate.BARE }
    val daemon = plan.pods.filter { it.fate == DrainFate.DAEMON_SET }
    val mirror = plan.pods.filter { it.fate == DrainFate.MIRROR }
    Text(pluralStringResource(R.plurals.drain_evict, evict.size, evict.size), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
    if (evict.isEmpty()) EmptyNote(stringResource(R.string.drain_evict_none))
    PodRows(evict, state, started, running, heldTold, onRetry)
    if (bare.isNotEmpty()) {
      Text(pluralStringResource(R.plurals.drain_bare, bare.size, bare.size), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
      Text(stringResource(if (withBare) R.string.drain_bare_evicted else R.string.drain_bare_skipped), style = MaterialTheme.typography.bodySmall, color = if (withBare) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
      Tick(stringResource(R.string.drain_bare_choice), withBare, enabled = !started, onWithBare)
      if (withBare) PodRows(bare, state, started, running, heldTold, onRetry)
      else bare.forEach { Selectable { Text("${it.namespace}/${it.name}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall) } }
    }
    if (daemon.isNotEmpty() || mirror.isNotEmpty()) {
      Text(stringResource(R.string.drain_left, daemon.size + mirror.size), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
      if (daemon.isNotEmpty()) Left(pluralStringResource(R.plurals.drain_left_daemon, daemon.size, daemon.size), daemon)
      if (mirror.isNotEmpty()) Left(pluralStringResource(R.plurals.drain_left_mirror, mirror.size, mirror.size), mirror)
    }
    if (running && started && plan.targets(withBare).any { state.step(it) == DrainStep.BLOCKED || state.step(it) == DrainStep.BUSY }) {
      Text(stringResource(R.string.drain_asks_again, NodeDrain.HELD_EVERY * NodeDrain.REREAD_MS / 1_000, NodeDrain.PATIENCE * NodeDrain.REREAD_MS / 60_000), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (!started) {
      val targets = plan.targets(withBare)
      val held = targets.count { state.checks[it.uid]?.blocked == true }
      val refused = targets.count { state.checks[it.uid]?.let { c -> !c.ok && !c.blocked && !c.busy } == true }
      val busy = targets.count { state.checks[it.uid]?.busy == true }
      val line =
        when {
          !state.checked -> stringResource(R.string.drain_checking, targets.count { it.uid in state.checks }, targets.size)
          state.cordonRefused != null -> stringResource(R.string.drain_check_cordon_refused)
          targets.isEmpty() -> stringResource(if (plan.cordoned) R.string.drain_check_nothing else R.string.drain_check_cordon_only)
          held + refused + busy == 0 -> stringResource(if (plan.cordoned) R.string.drain_check_ok_cordoned else R.string.drain_check_ok, targets.size)
          held + refused == 0 -> stringResource(R.string.drain_check_busy, busy, targets.size)
          else -> null
        }
      if (line == null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(stringResource(R.string.drain_check_title, targets.size), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          listOf(R.string.drain_check_accepted to targets.size - held - refused - busy, R.string.drain_check_held to held, R.string.drain_check_refused to refused, R.string.drain_check_turned_away to busy)
            .filter { (_, count) -> count > 0 }
            .forEach { (what, count) -> ValueRow(stringResource(what), "$count") }
        }
      } else Text(line, style = MaterialTheme.typography.bodySmall, color = if (state.checked && (state.cordonRefused != null || refused > 0)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** The [pods] of a section: the ones still on the node, those that wait for something first, then the names of the ones gone. */
@Composable
private fun PodRows(pods: List<DrainPod>, state: DrainState, started: Boolean, running: Boolean, heldTold: Boolean, onRetry: (String) -> Unit) {
  val rows = state.rows(pods, started)
  rows.here.forEach { pod -> key(pod.uid) { PodRow(pod, state, started, running, heldTold, onRetry) } }
  if (rows.gone.isNotEmpty()) Left(stringResource(R.string.drain_gone, rows.gone.size), rows.gone)
}

/** How far a drain under way is: right over its Stop, as the pods above scroll. */
@Composable
fun DrainFar(state: DrainState, withBare: Boolean) {
  val far = state.progress(withBare)
  if (far.total == 0) return
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(far.words.text(), style = MaterialTheme.typography.bodyMedium)
    ProgressBar({ far.gone.toFloat() / far.total })
  }
}

/** One pod of a drain: its name, what owns it, what is lost with it, what holds it, and how far its eviction is. */
@Composable
private fun PodRow(pod: DrainPod, state: DrainState, started: Boolean, running: Boolean, heldTold: Boolean, onRetry: (String) -> Unit) {
  val check = state.checks[pod.uid]
  val progress = state.pods[pod.uid]
  val step = progress?.step ?: DrainStep.WAITING
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      HealthGlyph(
        when {
          !started -> if (check == null) Health.PENDING else if (check.ok) Health.OK else if (check.blocked || check.busy) Health.WARN else Health.FAIL
          step == DrainStep.GONE -> Health.OK
          step == DrainStep.BLOCKED || step == DrainStep.BUSY -> Health.WARN
          step == DrainStep.FAILED -> Health.FAIL
          else -> Health.PENDING
        },
        Modifier.padding(top = 4.dp),
      )
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Selectable { Text(pod.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
        Text(listOfNotNull(pod.namespace, pod.owner).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (pod.owner == null) Text(stringResource(R.string.drain_pod_bare), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        if (pod.emptyDirs.isNotEmpty()) Text(stringResource(R.string.drain_pod_empty_dir, pod.emptyDirs.joinToString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        // Told of all of them at once when no other node takes any ([DrainPlan.stranded]).
        if (step != DrainStep.GONE && !(pod.nowhere == Nowhere.CLOSED && state.plan?.otherNodes == 0)) {
          pod.nowhere?.let { Text(stringResource(it.words), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (pod.only != null && step != DrainStep.GONE) Text(stringResource(R.string.drain_pod_only), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        pod.cost?.takeIf { step != DrainStep.GONE }?.let {
          Text(stringResource(it.words), style = MaterialTheme.typography.bodySmall, color = if (it.ends) LookoutTheme.colors.healthWarn else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // A budget that holds a pod is a reason, not a fault: the glyph carries the warning.
        state.heldBy(pod, started)?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (!started) {
          // What the API server said of the dry run is worth a line only when it is not a plain yes.
          if (check != null && !check.ok) Text(if (check.busy) stringResource(R.string.drain_pod_check_busy, check.said.orEmpty()) else stringResource(if (check.blocked) R.string.drain_pod_check_held else R.string.drain_pod_check_refused, check.said.orEmpty()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (!(heldTold && step == DrainStep.BLOCKED)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              when (step) {
                DrainStep.WAITING -> stringResource(R.string.drain_step_waiting)
                DrainStep.EVICTING -> stringResource(R.string.drain_step_evicting)
                DrainStep.LEAVING -> state.stopping(pod, rememberNow(every = 1_000)).text()
                DrainStep.GONE -> stringResource(R.string.drain_step_gone)
                DrainStep.BLOCKED -> stringResource(R.string.drain_step_blocked, progress?.said.orEmpty())
                DrainStep.BUSY -> stringResource(R.string.drain_step_busy, progress?.said.orEmpty())
                DrainStep.FAILED -> stringResource(R.string.drain_step_failed, progress?.said.orEmpty())
              },
              style = MaterialTheme.typography.bodySmall,
              color = if (step == DrainStep.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.weight(1f),
            )
            if (step == DrainStep.BLOCKED || step == DrainStep.BUSY || step == DrainStep.FAILED) {
              FilledTonalButton(onClick = { onRetry(pod.uid) }, modifier = Modifier.padding(start = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.drain_retry)) }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun StepRow(health: Health, text: String, refused: String?) {
  Column {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      HealthGlyph(health)
      Text(text, style = MaterialTheme.typography.titleSmall)
    }
    refused?.let { AnswerError(it, style = MaterialTheme.typography.bodySmall) }
  }
}

/** The names of [pods], under [why] they have no row: left on the node, or gone from it. */
@Composable
private fun Left(why: String, pods: List<DrainPod>) {
  Column {
    Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Selectable { Text(pods.joinToString("\n") { "${it.namespace}/${it.name}" }, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
  }
}

/** A choice to tick, its whole line a target of 48 dp. */
@Composable
fun Tick(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
  Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Checkbox) { onChange(!checked) },
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
  }
}

/** The requests of a drain as they are sent: the cordon, then one Eviction per pod, the first one whole. */
@Composable
private fun DrainRequests(state: DrainState, withBare: Boolean) {
  val plan = state.plan ?: return
  val first = plan.targets(withBare).firstOrNull()
  val shown =
    listOfNotNull(
        state.cordonRequest?.let { "${it.method} ${it.path}\n${it.body.orEmpty()}" },
        first?.let { "POST ${Drain.evictionPath(it.namespace, it.name)}\n${Drain.eviction(it.namespace, it.name, it.uid)}" },
      )
      .joinToString("\n")
  if (shown.isEmpty()) return
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
      Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.drain_requests), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Selectable { Text(shown, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
        if (first != null && plan.targets(withBare).size > 1) Text(stringResource(R.string.drain_requests_each, plan.targets(withBare).size - 1), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Box { CopyButton(stringResource(R.string.copy_requests)) { shown } }
    }
  }
}
