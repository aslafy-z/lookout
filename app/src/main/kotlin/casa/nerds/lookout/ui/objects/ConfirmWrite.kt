package casa.nerds.lookout.ui.objects

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import casa.nerds.lookout.ui.components.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.rememberUpdatedState
import casa.nerds.lookout.data.Proof
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionView
import casa.nerds.lookout.kube.AutoscalerHold
import casa.nerds.lookout.kube.DiffLine
import casa.nerds.lookout.kube.DiffMark
import casa.nerds.lookout.kube.LineDiff
import casa.nerds.lookout.kube.ObjectChangedException
import casa.nerds.lookout.kube.ObjectEdit
import casa.nerds.lookout.kube.PartlyDoneException
import casa.nerds.lookout.kube.Rollout
import casa.nerds.lookout.kube.RolloutPhase
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.TemplateReach
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.requireUnlock
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.components.operationNotice
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.STACKED_FONT
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Notice
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.ui.components.nextIsRecheck
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.rememberSheetCluster
import casa.nerds.lookout.ui.components.OnCluster
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.text

/** What the check of a change [said] that does not stop it. */
@Composable
internal fun CheckCaution(said: Txt) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HealthGlyph(Health.WARN, Modifier.padding(top = 4.dp), size = 10.dp)
    Text(said.text(), style = MaterialTheme.typography.bodyMedium)
  }
}

/**
 * Names the change and its target, lets its options be chosen, checks it with a server-side dry
 * run that also gives the exact request to show, then asks for the screen lock before sending
 * it. [managed] is the caution of an object its owner keeps as Git has it, if it is one:
 * what becomes of the change. A check or a send that does not go through is a notice of its kind
 * ([operationNotice]); when the next step is to read the live state again, the sheet's button
 * does it ("Check again"). [admission] is what the page's object goes through, which the sheet
 * tells of the change. [onDone] gets a message to show, or null when cancelled.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConfirmWrite(initial: WriteAction, managed: Notice?, write: suspend (WriteAction, dryRun: Boolean, Proof?) -> Sent, cluster: StoredCluster? = null, admission: AdmissionView? = null, onDone: (String?) -> Unit) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  var action by remember { mutableStateOf(initial) }
  // Counts the checks asked again ("Check again"), each a new dry run of the same change.
  var checks by remember { mutableIntStateOf(0) }
  var passed by remember(action, checks) { mutableStateOf<Boolean?>(null) }
  var checkNotice by remember(action, checks) { mutableStateOf<Notice?>(null) }
  var request by remember(action) { mutableStateOf<Sent?>(null) }
  var busy by remember { mutableStateOf(false) }
  // A send's failure belongs to the change it sent: another option starts over from its check.
  var error by remember(action) { mutableStateOf<Notice?>(null) }
  // The last send got no answer: the next check reads a state that may already hold it.
  var unconfirmed by remember(action) { mutableStateOf(false) }
  // What is still to ask for after a change that stopped midway.
  var left by remember(action) { mutableStateOf<WriteAction?>(null) }
  // The cluster and the write the sheet opened with: what it names is where its change goes.
  val target = rememberSheetCluster(cluster)
  val send = remember { write }
  // The count a workload at 0 had, when Lookout took it there: only the device knows it.
  val before = remember { (initial as? WriteAction.Scale)?.let { scale -> target?.let { app.scaledDown.before(it.key, scale) } } }
  val scaled = { done: WriteAction -> if (done is WriteAction.Scale && target != null) app.scaledDown.sent(target.key, done) }
  val steps = ConfirmSteps(send) { a -> requireUnlock(context, context.getString(titleOf(a)), "${listOf(a.namespace, a.name).filter { it.isNotEmpty() }.joinToString("/")}", target) }

  LaunchedEffect(action, checks) {
    passed = null
    // Nothing is checked before the person picked what the change is about.
    if (asksOf(action) != null) return@LaunchedEffect
    runCatching { steps.check(action) }
      .onSuccess { request = it; passed = true }
      .onFailure { e ->
        // A scale read live from another count than the page's starts again from it, and is checked again.
        rebased(action, e)?.let { action = it } ?: run {
          checkNotice =
            when {
              // After a send with no answer: an object changed, or a name taken, may be that send's own doing.
              unconfirmed && e is ObjectChangedException -> changedSince()
              unconfirmed && (e as? KubeApiException)?.code == CONFLICT -> existsSince()
              else -> changeNotice(app, e, dryRun = true, action = action)
            }
          passed = false
        }
      }
  }
  // What the sheet's button does next: read the live state again when that is the way on, else send.
  val recheck = nextIsRecheck(error, checkNotice)
  val failure = error ?: checkNotice
  val failureScrolls = LocalDensity.current.fontScale >= STACKED_FONT

  // While the request is out the sheet closes with its button only: a swipe would leave the person not knowing whether it landed.
  val pinned by rememberUpdatedState(busy)
  // The sheet opens at the height of what it holds, never half way: its buttons are at its bottom.
  Sheet(onDismissRequest = { if (!pinned) onDone(null) }, sheetState = rememberSheetState(confirmValueChange = { it != SheetValue.Hidden || !pinned }), marked = target) {
    // The buttons stay in view under the part that scrolls: a long request never hides them.
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SheetTitle(stringResource(titleOf(action)))
        OnCluster(target)
        Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
          Column(Modifier.padding(16.dp)) {
            Selectable { Text(action.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
            if (action.namespace.isNotEmpty()) Selectable { Text(action.namespace, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
          }
        }
        Text(stringResource(effectOf(action)), style = MaterialTheme.typography.bodyMedium)
        // While the request is out the change stays the one that was sent: its answer is about that one.
        when (val a = action) {
          is WriteAction.Scale -> {
            // The page read another count than the cluster has now: the stepper counts from the live one.
            (initial as? WriteAction.Scale)?.from?.takeIf { it != a.from }?.let { shown ->
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HealthGlyph(Health.WARN, Modifier.padding(top = 4.dp), size = 10.dp)
                Text(stringResource(R.string.write_scale_live, a.from, shown), style = MaterialTheme.typography.bodyMedium)
              }
            }
            a.autoscaler?.let { hold -> AutoscalerOwns(hold, a.to, enabled = !busy) { action = WriteAction.AutoscalerRange(a.namespace, hold) } }
            Stepper(!busy, stringResource(R.string.write_replicas, a.from, a.to), stringResource(R.string.write_replicas_fewer), stringResource(R.string.write_replicas_more), down = { if (a.to > 0) action = a.copy(to = a.to - 1) }, up = { action = a.copy(to = a.to + 1) })
            before?.takeIf { a.from == 0 && a.to != it }?.let { count ->
              TextButton(onClick = { action = a.copy(to = count) }, enabled = !busy) { Text(stringResource(R.string.write_scale_back, count)) }
            }
          }
          is WriteAction.AutoscalerRange -> {
            Stepper(!busy, stringResource(R.string.write_range_min, a.fromMin, a.min), stringResource(R.string.write_range_min_lower), stringResource(R.string.write_range_min_raise), down = { if (a.min > a.floor) action = a.copy(min = a.min - 1) }, up = { if (a.min < a.max) action = a.copy(min = a.min + 1) })
            Stepper(!busy, stringResource(R.string.write_range_max, a.fromMax, a.max), stringResource(R.string.write_range_max_lower), stringResource(R.string.write_range_max_raise), down = { if (a.max > maxOf(a.min, 1)) action = a.copy(max = a.max - 1) }, up = { action = a.copy(max = a.max + 1) })
          }
          is ModuleWrite -> a.parts.forEach { part -> ModulePart(part, enabled = !busy) { action = it } }
          is WriteAction.RunCronJob -> Text(stringResource(R.string.write_run_now_job, a.job), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
          is WriteAction.Rollback -> {
            Text(stringResource(R.string.write_rollback_revisions, a.from, a.revision), style = MaterialTheme.typography.titleMedium)
            Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
              Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.write_rollback_now, a.from), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Selectable { Text(a.fromImages.joinToString("\n").ifEmpty { stringResource(R.string.write_rollback_no_image) }, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
              }
            }
            RollbackHistory(a, enabled = !busy) { picked -> action = a.copy(holder = picked.holder, revision = picked.revision, images = picked.images) }
          }
          else -> Unit
        }
        detailOf(action)?.let { Details(listOf(stringResource(it))) }
        managed?.let { NoticeView(it) }
        request?.caution?.let { CheckCaution(it) }
        request?.diff?.let { DiffBlock(it) }
        // The webhooks and policies the change goes through, the one down when the check fails on it: over the request, whose
        // length (a Job's whole template) would leave it out of view.
        AdmissionThroughBlock(admission, action, request)
        request?.let { sent ->
          Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(stringResource(R.string.write_request), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
              Selectable {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  (sent.ahead + sent).forEach { one ->
                    Text("${one.method} ${one.path}", fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
                    one.body?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
                  }
                }
              }
            }
          }
        }
        if (failureScrolls) failure?.let { ScrolledFailure(it) }
      }
      val asks = asksOf(action)
      if (asks != null) NoticeView(Notice(Cause.INFO, asks, scope = Scope.OPERATION)) else if (failure == null || !failureScrolls) CheckLine(passed, failure, unmoved(action))
      Button(
        enabled = !busy && (recheck || canSend(action, passed = passed == true, busy = busy)),
        onClick = {
          if (recheck) {
            // Reads the live state again with a new dry run; the request is sent only from a check that passed.
            error = null
            checks++
            left?.let { action = it }
            return@Button
          }
          busy = true
          error = null
          val confirmed = action
          scope.launch {
            try {
              steps.send(confirmed)
              scaled(confirmed)
              onDone(context.getString(R.string.write_done, confirmed.name))
            } catch (e: Exception) {
              left = (e as? PartlyDoneException)?.left
              // Refused because the count moved since the check: the sheet shows the live count to pick from again.
              rebased(confirmed, e)?.let { action = it } ?: changeNotice(app, e, dryRun = false, action = confirmed).let { n ->
                error = n
                unconfirmed = n.cause == Cause.FAILED
                // A send with no answer may have landed: the count it left is kept all the same.
                if (unconfirmed) scaled(confirmed)
              }
            } finally {
              busy = false
            }
          }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
      ) {
        Text(stringResource(if (recheck) R.string.notice_fix_recheck else R.string.write_confirm))
      }
      // An edit was written on a form or in the editor under this sheet: leaving goes back to it.
      val edit = action is WriteAction.Edit || action is WriteAction.EditYaml
      TextButton(onClick = { onDone(null) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(if (edit) R.string.write_back else R.string.write_cancel)) }
    }
  }
}

/** A count to step down or up, [shown] between its two buttons, which a screen reader calls [fewer] and [more]; it reads the count again as it changes. */
@Composable
private fun Stepper(enabled: Boolean, shown: String, fewer: String, more: String, down: () -> Unit, up: () -> Unit) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    FilledTonalButton(onClick = down, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text("−", modifier = Modifier.clearAndSetSemantics { contentDescription = fewer }) }
    Text(shown, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite })
    FilledTonalButton(onClick = up, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) { Text("+", modifier = Modifier.clearAndSetSemantics { contentDescription = more }) }
  }
}

/**
 * What a Scale sheet to [count] says when an autoscaler sets the count: a scale here is undone at its
 * next sync, or stops the autoscaler at 0, and its range is what to change; [edit] turns the sheet to that change.
 */
@Composable
private fun AutoscalerOwns(hold: AutoscalerHold, count: Int, enabled: Boolean, edit: () -> Unit) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HealthGlyph(Health.WARN, Modifier.padding(top = 4.dp), size = 10.dp)
    Text(stringResource(if (hold.stopsAt(count)) R.string.write_scale_autoscaler_stops else R.string.write_scale_autoscaled), style = MaterialTheme.typography.bodyMedium)
  }
  ValueRow(hold.name, "${hold.min} – ${hold.max}", fontFamily = Mono)
  TextButton(onClick = edit, enabled = enabled) { Text(stringResource(R.string.write_scale_edit_range)) }
}

/**
 * Where a sheet's dry run stands, or why the change did not go through: checking, accepted (a
 * note, or what to do first while the change is [unmoved]), or [failed] as its notice. Its fixes other than "Check again", which the sheet's button
 * does, are not offered: a sheet opens no page.
 */
@Composable
internal fun CheckLine(passed: Boolean?, failed: Notice?, unmoved: Boolean = false) {
  when {
    failed != null -> NoticeView(failed)
    passed == true && unmoved -> NoticeView(Notice(Cause.INFO, txt(R.string.write_unmoved), scope = Scope.OPERATION))
    passed == true -> NoticeView(Notice(Cause.SUCCESS, txt(R.string.write_dry_run_ok), scope = Scope.OPERATION))
    else -> Reading(stringResource(R.string.write_checking))
  }
}

/** [failed] as the last thing of a sheet's scrolling part, brought into view when it shows. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ScrolledFailure(failed: Notice) {
  val view = remember { BringIntoViewRequester() }
  LaunchedEffect(failed) {
    // It has a place to scroll to once the frame that adds it is laid out.
    withFrameNanos {}
    view.bringIntoView()
  }
  Box(Modifier.bringIntoViewRequester(view)) { NoticeView(failed) }
}

/**
 * [e], a change that did not go through, as its notice; an object that changed under an edit is
 * Lookout's own refusal, which says where the text is. [recheck]: the sheet's button reads the
 * live state again.
 */
internal fun changeNotice(app: LookoutApplication, e: Throwable, dryRun: Boolean, recheck: Boolean = true, action: WriteAction? = null): Notice =
  if (e is ObjectChangedException) Notice(Cause.REJECTED, txt(R.string.notice_op_not_sent), txt(R.string.yaml_conflict), scope = Scope.OPERATION)
  else operationNotice(e, app.failure(e), dryRun, recheck, action?.name, action?.let(::pluralOf))

/** The plural of the object [action] changes, from the path it is sent to; null for an action that names a kind only. */
internal fun pluralOf(action: WriteAction): String? =
  when (action) {
    is WriteAction.Edit -> action.path
    is WriteAction.EditYaml -> action.path
    is WriteAction.Delete -> action.path
    else -> null
  }?.trimEnd('/')?.split('/')?.dropLast(1)?.lastOrNull()

/** A check after a send that got no answer finds the object changed: maybe by that send. */
internal fun changedSince(): Notice = Notice(Cause.INFO, txt(R.string.notice_op_changed), txt(R.string.notice_op_changed_body), tone = Tone.CAUTION, scope = Scope.OPERATION)

/** A check after a send that got no answer finds the name it creates taken: maybe by that send. */
internal fun existsSince(): Notice = Notice(Cause.INFO, txt(R.string.notice_op_exists), txt(R.string.notice_op_exists_body), tone = Tone.CAUTION, scope = Scope.OPERATION)

private const val CONFLICT = 409

/** The lines an edit changes, removed ones in the error colors and added ones in the OK colors, with a copy of the whole as text. */
@Composable
private fun DiffBlock(lines: List<DiffLine>) {
  val colors = LookoutTheme.colors
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(vertical = 4.dp)) {
      Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.write_diff), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        if (lines.isNotEmpty()) CopyButton(stringResource(R.string.write_diff_copy)) { LineDiff.text(lines) }
      }
      if (lines.isEmpty()) Text(stringResource(R.string.write_diff_none), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp))
      else Text(stringResource(R.string.write_diff_note), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 4.dp))
      Selectable { Column { lines.forEach { line ->
        val (sign, background, color) =
          when (line.mark) {
            DiffMark.ADDED -> Triple("+ ", colors.healthOkContainer, colors.onHealthOkContainer)
            DiffMark.REMOVED -> Triple("- ", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
            DiffMark.SAME -> Triple("  ", Color.Transparent, MaterialTheme.colorScheme.onSurface)
            DiffMark.WHERE -> Triple("", Color.Transparent, MaterialTheme.colorScheme.onSurfaceVariant)
          }
        if (line.mark == DiffMark.WHERE) Text(line.text, style = MaterialTheme.typography.labelSmall, color = color, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        else Text(sign + line.text, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.fillMaxWidth().background(background).padding(horizontal = 12.dp))
      } } }
    }
  }
}

/** What an integration's change shows of itself; [pick] gets the change with another choice. */
@Composable
private fun ModulePart(part: WritePart, enabled: Boolean, pick: (ModuleWrite) -> Unit) {
  when (part) {
    is WritePart.Options ->
      Chips { part.options.forEach { o -> FilterChip(selected = o.on, enabled = enabled, onClick = { pick(o.toggled) }, label = { Text(stringResource(o.label)) }, modifier = Modifier.heightIn(min = 48.dp)) } }
    is WritePart.Names -> Text(part.line.text(), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
    is WritePart.Risk -> Text(stringResource(part.line), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    is WritePart.Several -> {
      Text(part.title.text(), style = MaterialTheme.typography.labelLarge)
      Chips { part.choices.forEach { c -> FilterChip(selected = c.on, enabled = enabled, onClick = { pick(c.toggled) }, label = { Text(c.name, fontFamily = Mono) }, modifier = Modifier.heightIn(min = 48.dp)) } }
    }
    is WritePart.Pick -> {
      Text(part.title.text(), style = MaterialTheme.typography.labelLarge)
      Chips { part.choices.forEach { c -> FilterChip(selected = part.picked == c, enabled = enabled, onClick = { pick(part.pick(c)) }, label = { Text(c, fontFamily = Mono) }, modifier = Modifier.heightIn(min = 48.dp)) } }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(chips: @Composable () -> Unit) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
}

/** The word on the button that starts [a]. */
@StringRes
fun labelOf(a: WriteAction): Int =
  when (a) {
    is ModuleWrite -> a.label
    is WriteAction.Restart -> R.string.write_restart
    is WriteAction.Scale -> R.string.write_scale
    is WriteAction.AutoscalerRange -> R.string.write_range
    is WriteAction.Delete -> if (a.force) R.string.delete_force else if (a.kind == "Pod" && a.group.isNullOrEmpty()) R.string.write_delete_pod else R.string.delete
    is WriteAction.DeleteNodeShell -> R.string.write_delete_pod
    is WriteAction.Cordon -> if (a.cordon) R.string.write_cordon else R.string.write_uncordon
    is WriteAction.Evict -> R.string.write_evict
    is WriteAction.RunCronJob -> R.string.write_run_now
    is WriteAction.CronSuspend -> if (a.suspend) R.string.write_flux_suspend else R.string.write_flux_resume
    is WriteAction.Rollback -> R.string.write_rollback
    is WriteAction.RolloutPause -> if (a.pause) R.string.write_rollout_pause else R.string.write_rollout_resume
    is WriteAction.Edit, is WriteAction.EditYaml -> R.string.edit
    is WriteAction.Create -> R.string.create_yaml
  }

/** Whether [a] undoes the [rollout] of its page, which failed or brings a pod that fails: the first of its changes for as long as it does. */
fun undoes(a: WriteAction, rollout: Rollout?): Boolean = a is WriteAction.Rollback && rollout != null && (rollout.told == RolloutPhase.FAILED || (rollout.told == RolloutPhase.RUNNING && rollout.failing))

/** Whether [a] is seldom needed on its page, given its [rollout]: the first to go in the menu of a short action bar ([PageAction.menu]). */
fun inMenu(a: WriteAction, rollout: Rollout?): Boolean = (a is WriteAction.Rollback && !undoes(a, rollout)) || a is WriteAction.RolloutPause || (a is ModuleWrite && a.seldom)

/** Where the button that starts [a] sits among a page's actions. */
fun roleOf(a: WriteAction): ActionRole = if (a is WriteAction.Delete || a is WriteAction.DeleteNodeShell || (a is ModuleWrite && a.destructive)) ActionRole.DESTRUCTIVE else ActionRole.CHANGE

internal fun titleOf(a: WriteAction) =
  when (a) {
    is ModuleWrite -> a.title
    is WriteAction.Restart -> R.string.write_restart_title
    is WriteAction.Scale -> R.string.write_scale_title
    is WriteAction.AutoscalerRange -> R.string.write_range_title
    is WriteAction.Delete -> deleteTitle(a)
    is WriteAction.DeleteNodeShell -> R.string.node_shell_delete_title
    is WriteAction.Cordon -> if (a.cordon) R.string.write_cordon_title else R.string.write_uncordon_title
    is WriteAction.Evict -> R.string.write_evict_title
    is WriteAction.RunCronJob -> R.string.write_run_now_title
    is WriteAction.CronSuspend -> if (a.suspend) R.string.write_cron_suspend_title else R.string.write_cron_resume_title
    is WriteAction.Rollback -> R.string.write_rollback_title
    is WriteAction.RolloutPause -> if (a.pause) R.string.write_rollout_pause_title else R.string.write_rollout_resume_title
    is WriteAction.EditYaml -> R.string.write_yaml_title
    is WriteAction.Create -> R.string.create_title
    is WriteAction.Edit ->
      when (val e = a.edit) {
        is ObjectEdit.Image -> R.string.write_edit_image_title
        is ObjectEdit.Size -> R.string.write_edit_size_title
        is ObjectEdit.Env -> if (e.value == null) R.string.write_edit_env_remove_title else R.string.write_edit_env_title
        is ObjectEdit.Resources -> if (e.quantity == null) R.string.write_edit_resources_remove_title else R.string.write_edit_resources_title
        is ObjectEdit.Data -> if (e.value == null) R.string.write_edit_data_remove_title else R.string.write_edit_data_title
        is ObjectEdit.Field -> if (e.value == null) R.string.write_edit_field_remove_title else R.string.write_edit_field_title
        is ObjectEdit.Meta ->
          when {
            e.annotation -> if (e.value == null) R.string.write_edit_annotation_remove_title else R.string.write_edit_annotation_title
            else -> if (e.value == null) R.string.write_edit_label_remove_title else R.string.write_edit_label_title
          }
      }
  }

/** What the sheet of [a] keeps folded under its one line, when there is more to say. */
@StringRes
private fun detailOf(a: WriteAction): Int? =
  when (a) {
    is ModuleWrite -> a.detail
    is WriteAction.Rollback -> R.string.write_rollback_detail
    else -> null
  }

internal fun effectOf(a: WriteAction) =
  when (a) {
    is ModuleWrite -> a.effect
    is WriteAction.Restart ->
      when (a.reach) {
        TemplateReach.ONCE_DELETED -> R.string.write_restart_on_delete_effect
        TemplateReach.FROM_PARTITION -> R.string.write_restart_partition_effect
        TemplateReach.ALL_AT_ONCE -> R.string.write_restart_recreate_effect
        else -> R.string.write_restart_effect
      }
    is WriteAction.Scale -> R.string.write_scale_effect
    is WriteAction.AutoscalerRange -> R.string.write_range_effect
    is WriteAction.Delete -> deleteEffect(a)
    is WriteAction.DeleteNodeShell -> R.string.node_shell_delete_effect
    is WriteAction.Cordon -> if (a.cordon) R.string.write_cordon_effect else R.string.write_uncordon_effect
    is WriteAction.Evict -> R.string.write_evict_effect
    is WriteAction.RunCronJob -> R.string.write_run_now_effect
    is WriteAction.CronSuspend -> if (a.suspend) R.string.write_cron_suspend_effect else R.string.write_cron_resume_effect
    is WriteAction.Rollback ->
      when (a.reach) {
        TemplateReach.ONCE_DELETED -> R.string.write_rollback_on_delete_effect
        TemplateReach.FROM_PARTITION -> R.string.write_rollback_partition_effect
        TemplateReach.ALL_AT_ONCE -> R.string.write_rollback_recreate_effect
        else -> R.string.write_rollback_effect
      }
    is WriteAction.RolloutPause -> if (a.pause) R.string.write_rollout_pause_effect else R.string.write_rollout_resume_effect
    is WriteAction.EditYaml -> R.string.write_yaml_effect
    is WriteAction.Create -> R.string.create_effect
    is WriteAction.Edit ->
      when (val e = a.edit) {
        is ObjectEdit.Meta -> if (e.annotation) R.string.write_edit_annotation_effect else R.string.write_edit_label_effect
        is ObjectEdit.Data -> R.string.write_edit_data_effect
        is ObjectEdit.Field -> R.string.write_edit_field_effect
        is ObjectEdit.Size -> R.string.write_edit_size_effect
        is ObjectEdit.Image, is ObjectEdit.Env -> templateEffect(a.reach)
        is ObjectEdit.Resources -> if (a.resizes) R.string.write_edit_resize_effect else templateEffect(a.reach)
      }
  }

@StringRes
private fun templateEffect(reach: TemplateReach): Int =
  when (reach) {
    TemplateReach.ROLLOUT -> R.string.write_edit_template_effect
    TemplateReach.ONCE_RESUMED -> R.string.write_edit_template_paused_effect
    TemplateReach.ONCE_DELETED -> R.string.write_edit_template_on_delete_effect
    TemplateReach.FROM_PARTITION -> R.string.write_edit_template_partition_effect
    TemplateReach.ALL_AT_ONCE -> R.string.write_edit_template_recreate_effect
  }
