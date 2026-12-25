package casa.nerds.lookout.ui.integrations

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoOpStage
import casa.nerds.lookout.integrations.ArgoProgress
import casa.nerds.lookout.integrations.ArgoRefreshAsk
import casa.nerds.lookout.integrations.ArgoRefreshState
import casa.nerds.lookout.integrations.ArgoSyncProgress
import casa.nerds.lookout.integrations.ArgoTask
import casa.nerds.lookout.integrations.ArgoTaskState
import casa.nerds.lookout.integrations.ArgoTold
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ProgressBar
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay

/** The objects of a sync that a block lists before "and N more". */
private const val TASKS_SHOWN = 5

/** The clock of a block that tells something under way: it moves once a second while [running]. */
@Composable
internal fun argoClock(running: Boolean): Instant {
  var now by remember { mutableStateOf(Instant.now()) }
  LaunchedEffect(running) {
    now = Instant.now()
    while (running) {
      delay(1_000)
      now = Instant.now()
    }
  }
  return now
}

/**
 * What is under way on an app in a few words, for a row: the operation at its [stage] ("Sync
 * asked", "Syncing", "Terminating the sync"), or "Progressing" without one; then how far it is
 * ([synced] of [total], the hooks of [step], the [wave]) and for how long since [since] at [now].
 */
@Composable
fun argoUnderWayLine(stage: ArgoOpStage?, synced: Int, total: Int, step: String?, wave: Long?, since: Instant?, now: Instant): String =
  listOfNotNull(
    when (stage) {
      null -> argoHealthLabel(PROGRESSING)
      ArgoOpStage.ASKED -> stringResource(R.string.argo_progress_asked)
      ArgoOpStage.APPROVAL -> stringResource(R.string.intg_waiting_for_approval)
      ArgoOpStage.TERMINATING -> stringResource(R.string.argo_progress_terminating)
      else -> stringResource(R.string.argo_progress_syncing)
    },
    step?.let { stringResource(R.string.argo_progress_step, it) },
    if (stage != null && stage != ArgoOpStage.ASKED && total > 0) stringResource(R.string.now_argo_count, synced, total) else null,
    wave?.let { stringResource(R.string.argo_progress_wave, it) },
    since?.let { ArgoProgress.elapsed(Duration.between(it, now)) },
  ).joinToString(" · ")

/** The health Argo CD gives an app on its way to Healthy. */
private const val PROGRESSING = "Progressing"

private const val HEALTHY = "Healthy"

/**
 * What is under way on an Argo CD app, one block at the top of its Overview: its operation while
 * it is asked or runs (how far it is, the hooks or the wave it is at, what fails, runs or waits,
 * for how long), and how it ended once the page saw it run; else the refresh asked from the
 * page, until Argo CD has compared the app and what it found. A row of an object opens it.
 */
@Composable
internal fun ArgoProgressSection(told: ArgoTold, navigate: (NavKey) -> Unit) {
  val running = told.sync?.stage?.running == true || told.refresh == ArgoRefreshState.Waiting || told.refresh == ArgoRefreshState.Late
  val now = argoClock(running)
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      val sync = told.sync
      if (sync != null) SyncBlock(sync, now, navigate) else told.ask?.let { ask -> told.refresh?.let { RefreshBlock(ask, it, now) } }
    }
  }
}

@Composable
private fun Head(health: Health, title: String, end: String?) {
  Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    HealthGlyph(health)
    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
    end?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

@Composable
private fun Line(text: String, failing: Boolean = false, data: Boolean = false, modifier: Modifier = Modifier) {
  val color = if (failing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
  if (data) Selectable(modifier.padding(horizontal = 12.dp)) { Text(text, style = MaterialTheme.typography.bodySmall, color = color) }
  else Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = modifier.padding(horizontal = 12.dp))
}

@Composable
private fun SyncBlock(sync: ArgoSyncProgress, now: Instant, navigate: (NavKey) -> Unit) {
  val (title, health) =
    when (sync.stage) {
      ArgoOpStage.ASKED -> R.string.argo_progress_asked to Health.PENDING
      ArgoOpStage.RUNNING -> R.string.argo_progress_syncing to Health.PENDING
      ArgoOpStage.APPROVAL -> R.string.intg_waiting_for_approval to Health.WARN
      ArgoOpStage.TERMINATING -> R.string.argo_progress_terminating to Health.WARN
      ArgoOpStage.SUCCEEDED -> R.string.argo_progress_succeeded to Health.OK
      ArgoOpStage.FAILED -> R.string.argo_progress_failed to Health.FAIL
      ArgoOpStage.ERROR -> R.string.argo_progress_error to Health.FAIL
    }
  val span = sync.startedAt?.let { Duration.between(it, sync.finishedAt ?: now) }
  Head(health, stringResource(title), span?.takeIf { sync.stage.running }?.let(ArgoProgress::elapsed))
  if (sync.stage == ArgoOpStage.ASKED) {
    ProgressBar(null, Modifier.padding(horizontal = 12.dp))
    Line(stringResource(if (sync.automated) R.string.argo_progress_asked_auto else R.string.argo_progress_asked_line))
    return
  }
  if (sync.stage.running && sync.total > 0) {
    // The bar fills as objects are synced: what moves is what changed.
    val shown by animateFloatAsState(sync.synced.toFloat() / sync.total, label = "sync")
    ProgressBar({ shown }, Modifier.padding(horizontal = 12.dp))
  }
  val summary =
    if (sync.stage.running) {
      listOfNotNull(
        if (sync.total > 0) stringResource(R.string.argo_progress_count, sync.synced, sync.total) else null,
        sync.step?.let { stringResource(R.string.argo_progress_step, it) },
        sync.wave?.let { stringResource(R.string.argo_progress_wave, it) },
        if (sync.automated) stringResource(R.string.argo_progress_auto) else null,
      )
    } else {
      val revisions = sync.revisions.joinToString(" ") { Argo.short(it) }
      val took = span?.let(ArgoProgress::elapsed)
      listOfNotNull(
        when {
          sync.stage != ArgoOpStage.SUCCEEDED -> took?.let { stringResource(R.string.argo_progress_after, it) }
          revisions.isNotEmpty() && took != null -> stringResource(R.string.argo_progress_synced_to, revisions, took)
          revisions.isNotEmpty() -> stringResource(R.string.argo_progress_synced_to_now, revisions)
          else -> took?.let { stringResource(R.string.argo_progress_after, it) }
        },
        if (sync.automated) stringResource(R.string.argo_progress_auto) else null,
      )
    }
  if (summary.isNotEmpty()) Line(summary.joinToString(" · "))
  sync.approval?.let { Line(stringResource(R.string.argo_approval_prune, it.asks.text())) }
  // The message of a sync that failed is an error a person pastes elsewhere; one that went well is not.
  sync.message?.let { message ->
    if (sync.stage == ArgoOpStage.FAILED || sync.stage == ArgoOpStage.ERROR) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Line(message, failing = true, data = true, modifier = Modifier.weight(1f))
        CopyButton(stringResource(R.string.argo_operation_copy)) { message }
      }
    } else {
      Line(message, data = true)
    }
  }
  // Once it ended, what it did to each object is the list of its results, lower down.
  val tasks = if (sync.stage.running) sync.tasks else emptyList()
  if (tasks.isNotEmpty()) {
    Column { tasks.take(TASKS_SHOWN).forEach { TaskRow(it, navigate) } }
    if (tasks.size > TASKS_SHOWN) Line(stringResource(R.string.argo_progress_more, tasks.size - TASKS_SHOWN))
  }
}

/** One object of a sync that is not done: its state, kind and name, and what holds it; a tap opens it. */
@Composable
private fun TaskRow(task: ArgoTask, navigate: (NavKey) -> Unit) {
  val failed = task.state == ArgoTaskState.FAILED
  val detail =
    listOfNotNull(
      task.hook?.let { stringResource(R.string.argo_hook, it) },
      when (task.state) {
        ArgoTaskState.FAILED -> null
        ArgoTaskState.RUNNING -> stringResource(R.string.argo_task_running)
        ArgoTaskState.WAITING -> if (task.wave != 0L) stringResource(R.string.argo_task_waiting_wave, task.wave) else stringResource(R.string.argo_task_waiting)
      },
      task.message,
    ).joinToString(" · ")
  Surface(
    onClick = { navigate(ObjectKey(task.kind, task.namespace, task.name, task.group.ifEmpty { null })) },
    shape = Corners.inset,
    color = MaterialTheme.colorScheme.surfaceContainer,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
  ) {
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      HealthGlyph(if (failed) Health.FAIL else Health.PENDING)
      Column(Modifier.weight(1f)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          Text(task.kind, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
          Text(task.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
        }
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (failed) 6 else 2, overflow = TextOverflow.Ellipsis)
      }
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
  }
}

@Composable
private fun RefreshBlock(ask: ArgoRefreshAsk, state: ArgoRefreshState, now: Instant) {
  val waited = ArgoProgress.elapsed(Duration.between(ask.at, now))
  when (state) {
    ArgoRefreshState.Waiting -> {
      Head(Health.PENDING, stringResource(if (ask.hard) R.string.argo_refresh_hard_running else R.string.argo_refresh_running), waited)
      ProgressBar(null, Modifier.padding(horizontal = 12.dp))
    }
    ArgoRefreshState.Late -> {
      Head(Health.WARN, stringResource(R.string.argo_refresh_late), null)
      Line(stringResource(R.string.argo_refresh_late_line, waited))
    }
    is ArgoRefreshState.Done -> {
      Head(if (state.error != null) Health.FAIL else Health.OK, stringResource(if (ask.hard) R.string.argo_refresh_hard_done else R.string.argo_refresh_done), null)
      Line(refreshOutcome(state), failing = state.error != null)
    }
  }
}

/** What a refresh found, in a few words: "OutOfSync at 1a2b3c4", "Still Synced at 1a2b3c4", "Sync Unknown: ComparisonError". */
@Composable
internal fun refreshOutcome(state: ArgoRefreshState.Done): String {
  val sync = if (state.sync == "Unknown") stringResource(R.string.argo_sync_unknown) else state.sync
  if (state.error != null) return stringResource(R.string.argo_refresh_error, sync, state.error)
  val revision = state.revision?.split(' ')?.joinToString(" ") { Argo.short(it) }
  return when {
    revision == null -> stringResource(if (state.changed) R.string.argo_refresh_now else R.string.argo_refresh_still, sync)
    else -> stringResource(if (state.changed) R.string.argo_refresh_now_at else R.string.argo_refresh_still_at, sync, revision)
  }
}

/** [text] as the action bar tells it: gray while it is [working], red when it [failed], else green. */
private fun bar(text: String, working: Boolean, failed: Boolean, inFlight: Boolean): ProgressLine =
  ProgressLine(
    when {
      failed -> ActionNotices.failed(raw(text))
      working -> ActionNotices.info(raw(text))
      else -> ActionNotices.done(raw(text))
    },
    inFlight,
  )

/**
 * The line of the action bar for [told]: the operation while it is asked or runs and once it
 * ended, else the refresh asked from the page. A sync that succeeded goes on with the health it
 * leaves the app in: good news only once Healthy, red when Degraded or Missing. Good news takes
 * the color of a write's answer only when the page asked for it; that of auto-sync stays in the
 * secondary color.
 */
@Composable
fun argoNotice(told: ArgoTold?): ProgressLine? {
  told ?: return null
  val sync = told.sync
  if (sync != null) {
    val count = if (sync.total > 0) stringResource(R.string.argo_progress_count, sync.synced, sync.total) else null
    return when (sync.stage) {
      ArgoOpStage.ASKED -> bar(stringResource(R.string.argo_bar_asked), working = true, failed = false, inFlight = true)
      ArgoOpStage.RUNNING -> bar(listOfNotNull(stringResource(if (sync.automated) R.string.argo_bar_auto_syncing else R.string.argo_bar_syncing), count).joinToString(": "), working = true, failed = false, inFlight = true)
      ArgoOpStage.APPROVAL -> bar(stringResource(R.string.intg_waiting_for_approval), working = true, failed = false, inFlight = true)
      ArgoOpStage.TERMINATING -> bar(stringResource(R.string.argo_bar_terminating), working = true, failed = false, inFlight = true)
      ArgoOpStage.SUCCEEDED -> {
        val revisions = sync.revisions.joinToString(" ") { Argo.short(it) }
        val synced = if (revisions.isEmpty()) stringResource(R.string.argo_progress_succeeded) else stringResource(R.string.argo_progress_synced_to_now, revisions)
        val health = told.health
        val text = raw(listOfNotNull(synced, health?.let { argoHealthLabel(it) ?: it }).joinToString(" · "))
        val notice =
          when (health) {
            HEALTHY -> if (told.askedHere) ActionNotices.done(text) else ActionNotices.info(text)
            "Degraded", "Missing" -> ActionNotices.trouble(text)
            else -> ActionNotices.info(text)
          }
        ProgressLine(notice, inFlight = told.settling)
      }
      ArgoOpStage.FAILED,
      ArgoOpStage.ERROR -> bar(sync.message?.let { stringResource(R.string.argo_bar_failed, it) } ?: stringResource(R.string.argo_progress_failed), working = false, failed = true, inFlight = false)
    }
  }
  val ask = told.ask ?: return null
  return when (val state = told.refresh) {
    null -> null
    ArgoRefreshState.Waiting -> bar(stringResource(if (ask.hard) R.string.argo_bar_hard_refreshing else R.string.argo_bar_refreshing), working = true, failed = false, inFlight = true)
    ArgoRefreshState.Late -> bar(stringResource(R.string.argo_refresh_late), working = true, failed = false, inFlight = false)
    is ArgoRefreshState.Done -> bar(stringResource(R.string.argo_bar_refreshed, refreshOutcome(state)), working = false, failed = state.error != null, inFlight = false)
  }
}
