package casa.nerds.lookout.ui.integrations

import androidx.annotation.PluralsRes
import casa.nerds.lookout.ui.components.rememberChanges
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.data.ActionsOff
import casa.nerds.lookout.integrations.ArgoConditions
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.SectionTitle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.FilledTonalButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.lazy.itemsIndexed
import casa.nerds.lookout.ui.components.rememberRead
import casa.nerds.lookout.ui.objects.rowList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoAppView
import casa.nerds.lookout.integrations.ArgoCompared
import casa.nerds.lookout.integrations.ArgoHistory
import casa.nerds.lookout.integrations.ArgoOperation
import casa.nerds.lookout.integrations.ArgoProjects
import casa.nerds.lookout.integrations.SyncBlock
import casa.nerds.lookout.integrations.ArgoSourceLine
import casa.nerds.lookout.navigation.ObjectKey
import androidx.compose.ui.platform.LocalContext
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.ui.objects.OpenInBrowser
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.GlyphRoom
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.healthOf
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.integrations.ArgoApproval
import casa.nerds.lookout.integrations.ArgoApprovals
import casa.nerds.lookout.integrations.ArgoFollow
import casa.nerds.lookout.integrations.ArgoProgress
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.ui.objects.ResourcesRow
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.ListRow
import androidx.compose.ui.res.pluralStringResource
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.text.Logins
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.text

private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

/**
 * The Overview of an Argo CD app's page, above the sections every object has, in the order a
 * person asks: what is under way ([follow]: a refresh asked from the page, an operation), the
 * app's state line (auto-sync, an operation, what its health check says, whether its project's
 * sync windows keep it from syncing now), what Argo CD says is wrong ([ArgoProblems]), a
 * row to the Resources tab that counts what it manages and what needs a look ([managed], once
 * worked out; [openResources] opens the tab on a filter), how its last sync went, its sources,
 * its project and its history. Copy is offered for what a person pastes elsewhere (a revision, a
 * failed sync's message), never for a warning or a sync that went well. Its two states are the
 * page's headline. The AppProjects of the app's project name are read here. A history row opens
 * a sheet whose Rollback hands the entry to [onRollback]; [readOnly] dims it with the reason, and
 * so does auto-sync, which [onAutoSyncOff] turns off.
 */
@Composable
internal fun argoAppOverview(a: ArgoApp, v: ArgoAppView, readOnly: Boolean, follow: ArgoFollow, navigate: (NavKey) -> Unit, managed: Managed?, openResources: (ManagedFilter) -> Unit, onAutoSyncOff: () -> Unit, onRollback: (ArgoHistory) -> Unit): DesignedOverview {
  // The project lives in Argo CD's namespace, which may not be the app's: it is looked up by name.
  val projectName = a.spec.project
  val projects =
    rememberRead("argo-project|$projectName") { if (projectName.isEmpty()) null else versionOf(ArgoProjects.GROUP, ArgoProjects.KIND)?.let { kube().raw(ArgoProjects.namedPath(it, projectName)) } }
      ?.let { it.collectOnPage().value.value }
  val now = Instant.now()
  val project = ArgoProjects.forApp(a, projects?.let { ArgoProjects.pick(it, a.spec.project, a.metadata.namespace) }, now)
  var opened by remember { mutableStateOf<Long?>(null) }
  val health = a.status.health.message?.takeIf { it.isNotBlank() }
  val block = project?.block
  // What is under way leads the page; the operation it tells is not told again lower down.
  val told = ArgoProgress.told(a, follow, now)
  return DesignedOverview(
    items = {
      told?.let { item(key = "argo-progress") { ArgoProgressSection(it, navigate) } }
      if (ArgoApprovals.asked(a) is ArgoApproval.Deletion) item(key = "argo-approval") { WarnLine(stringResource(R.string.argo_approval_deletion)) }
      // The block above tells an operation under way: the pill does not repeat it.
      val busy = a.busy && told?.sync?.stage?.running != true
      if (a.autoSync || a.autoSyncOff || busy || health != null || block != null) {
        item(key = "argo-state") {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (a.autoSync || a.autoSyncOff || busy) {
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // A setting, not a state: no glyph.
                if (a.autoSync || a.autoSyncOff) StatusPill(stringResource(if (a.autoSync) R.string.argo_auto_sync else R.string.argo_auto_sync_off), null)
                if (busy) StatusPill(stringResource(R.string.argo_busy), Health.WARN)
              }
            }
            health?.let { Selectable { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            block?.let { WarnLine(stringResource(wordsOf(it))) }
          }
        }
      }
      val orphans = managed?.counts?.get(ManagedFilter.ORPHANED) ?: 0
      // The orphan warning opens the orphans Lookout found, once it found some.
      val ways: Map<String, () -> Unit> = if (orphans > 0) mapOf(ArgoConditions.ORPHANED to { openResources(ManagedFilter.ORPHANED) }) else emptyMap()
      val problems = ArgoConditions.problems(a)
      if (problems.isNotEmpty()) item(key = "argo-problems") { ArgoProblems(problems, now, ways) }
      // What it manages, with what the last sync did to each, is on the Resources tab: the Overview leads there.
      managed?.let { m -> item(key = "argo-resources") { ResourcesRow(m, stringResource(R.string.argo_resources_none), openResources) } }
      // While a sync runs, the block above tells it.
      a.status.operationState?.takeIf { told?.sync == null }?.let { op ->
        item(key = "argo-op-title") { SectionTitle(stringResource(R.string.argo_last_sync)) { Argo.operationCopy(op)?.let { message -> CopyButton(stringResource(R.string.argo_operation_copy)) { message } } } }
        item(key = "argo-op") { LastSync(op, managed?.counts.orEmpty(), now, openResources) }
      }
      item(key = "argo-sources") { SectionTitle(if (v.sources.size > 1) stringResource(R.string.argo_sources, v.sources.size) else stringResource(R.string.argo_source)) }
      itemsIndexed(v.sources, key = { i, _ -> "argo-s-$i" }) { _, s -> SourceCard(s) }
      project?.let { p -> item(key = "argo-project") { ProjectRow(p.name) { navigate(ObjectKey(ArgoProjects.KIND, p.namespace, p.name, ArgoProjects.GROUP)) } } }
      if (v.history.isNotEmpty()) {
        item(key = "argo-history") { SectionTitle(stringResource(R.string.argo_history)) }
        rowList("argo-h", v.history) { h -> HistoryRow(h, current = h === v.history.first(), now) { opened = h.id } }
      }
      if (a.autoSync) item(key = "argo-hint") { Text(stringResource(R.string.argo_rollback_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    },
    sheets = {
      v.history.firstOrNull { it.id == opened }?.let { entry ->
        val reason =
          when {
            readOnly -> (rememberChanges(a.metadata.namespace).off ?: ActionsOff.READ_ONLY).reason()
            a.autoSync -> stringResource(R.string.argo_rollback_hint)
            a.busy -> stringResource(R.string.argo_rollback_busy)
            block?.manual == false -> stringResource(wordsOf(block))
            Argo.sources(entry).isEmpty() -> stringResource(R.string.argo_rollback_no_source)
            else -> null
          }
        val turnOff = {
          opened = null
          onAutoSyncOff()
        }
        HistorySheet(entry, v.history, reason, turnOff.takeIf { a.autoSync && !a.busy && !readOnly }, now, onDismiss = { opened = null }) {
          opened = null
          onRollback(entry)
        }
      }
    },
  )
}

/** Why the project's sync windows keep the app from syncing now, in a sentence. */
private fun wordsOf(block: SyncBlock): Int =
  when {
    block.unreadable -> R.string.argo_app_window_unreadable
    block.byDeny && block.manual -> R.string.argo_app_window_deny_manual
    block.byDeny -> R.string.argo_app_window_deny
    block.manual -> R.string.argo_app_window_outside_manual
    else -> R.string.argo_app_window_outside
  }

@Composable
private fun WarnLine(text: String) {
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HealthGlyph(Health.WARN, size = 10.dp)
    Text(text, style = MaterialTheme.typography.bodySmall)
  }
}

/** The app's project by name; a tap opens its page. */
@Composable
private fun ProjectRow(name: String, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = Corners.inset, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(stringResource(R.string.argo_app_project), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
  }
}

/** One source: where it is, what of it is deployed, and the revision last compared, which copies whole. */
@Composable
private fun SourceCard(line: ArgoSourceLine) {
  val s = line.source
  val context = LocalContext.current
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Selectable(Modifier.weight(1f).padding(vertical = 12.dp)) {
        Column {
          Text(Logins.hidden(s.repoURL), fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
          Text(
            listOfNotNull(s.path ?: s.chart, s.targetRevision, s.ref?.let { stringResource(R.string.argo_source_ref, it) }, line.revision?.takeIf { it != s.targetRevision }?.let { Argo.short(it) }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      Argo.web(s, line.revision)?.let { url -> OpenInBrowser(url) { openBrowser(context, it) } }
      CopyButton(stringResource(if (line.revision != null) R.string.argo_revision else R.string.argo_target_revision_copy)) { line.revision ?: s.targetRevision.orEmpty() }
    }
  }
}

/**
 * How the last sync ended, as flat lines under its title: its phase and when, the cause in Argo
 * CD's message cut to [MESSAGE_LINES] lines, and by the [counts] of the Resources tab a row for the
 * resources it failed on and one for those it changed, each a way ([onOpen]) to them there. The
 * message of one that failed unfolds on a tap when the row leaves some of it out; the title
 * copies it.
 */
@Composable
internal fun LastSync(op: ArgoOperation, counts: Map<ManagedFilter, Int>, now: Instant, onOpen: (ManagedFilter) -> Unit) {
  val cause = Argo.operationSaid(op)?.let(ArgoConditions::cause)
  // The next sync starts folded.
  var open by rememberSaveable(op.startedAt) { mutableStateOf(false) }
  var cut by rememberSaveable(op.startedAt) { mutableStateOf(false) }
  val whole = Argo.operationCopy(op)?.takeIf { cut || it.trim() != cause }
  Column(Modifier.fillMaxWidth()) {
    // A row of the section like the one under it, glyph first; it is a control only when it unfolds.
    ListRow(
      onClick = if (whole == null) null else ({ open = !open }),
      verticalAlignment = if (whole == null) Alignment.CenterVertically else Alignment.Top,
      leading = { HealthGlyph(healthOf(op.phase), if (whole == null) Modifier else Modifier.padding(top = 4.dp)) },
      trailing = if (whole == null) null else ({ FoldChevron(open, Modifier.padding(end = 8.dp)) }),
    ) {
      Text(listOf(op.phase ?: stringResource(R.string.argo_unknown), agoPhrase(instant(op.finishedAt ?: op.startedAt), now)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
      if (cause != null && !(open && whole != null)) {
        val line: @Composable () -> Unit = {
          Text(cause, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = MESSAGE_LINES, overflow = TextOverflow.Ellipsis, onTextLayout = { cut = it.hasVisualOverflow })
        }
        // A row that unfolds keeps its taps: its message is selected once whole.
        if (whole == null) Selectable { line() } else line()
      }
    }
    // The whole width of the section: the message is long.
    if (open && whole != null) {
      Selectable(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) { Text(whole, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    LastSyncRow(counts[ManagedFilter.SYNC_FAILED] ?: 0, R.plurals.argo_last_sync_failed, Health.FAIL) { onOpen(ManagedFilter.SYNC_FAILED) }
    val changed = if (op.retryCount > 0) R.plurals.argo_last_try_changed else R.plurals.argo_last_sync_changed
    LastSyncRow(counts[ManagedFilter.CHANGED] ?: 0, changed, null) { onOpen(ManagedFilter.CHANGED) }
  }
}

/** How many objects ended a sync in one way, in [words], and the way to them; nothing for none. */
@Composable
private fun LastSyncRow(count: Int, @PluralsRes words: Int, health: Health?, onOpen: () -> Unit) {
  if (count == 0) return
  Hairline()
  ListRow(
    onClick = onOpen,
    leading = { if (health != null) HealthGlyph(health) else GlyphRoom() },
    trailing = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp).size(20.dp)) },
  ) {
    Text(pluralStringResource(words, count, count), style = MaterialTheme.typography.bodyMedium)
  }
}

/** One sync of the history: its id, what it deployed and when; a tap opens its sheet. */
@Composable
private fun HistoryRow(h: ArgoHistory, current: Boolean, now: Instant, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = Corners.inset, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(stringResource(R.string.argo_history_id, h.id), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(Argo.sources(h).mapNotNull { it.revision }.ifEmpty { listOfNotNull(h.revision) }.joinToString(" ") { Argo.short(it) }, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
      if (current) Text(stringResource(R.string.argo_history_current), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
      Text(ago(instant(h.deployedAt), now), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
  }
}

/**
 * One sync of the [history] in full: when, who asked, and each source with its revision, all
 * copyable, and what came in with it. Rollback is dimmed with [reason] when it cannot run;
 * [onAutoSyncOff] is offered when auto-sync is that reason.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun HistorySheet(entry: ArgoHistory, history: List<ArgoHistory>, reason: String?, onAutoSyncOff: (() -> Unit)?, now: Instant, onDismiss: () -> Unit, onRollback: () -> Unit) {
  Sheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      SheetTitle(stringResource(R.string.argo_history_title, entry.id))
      val deployed = instant(entry.deployedAt)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Fact(stringResource(R.string.argo_history_deployed), deployed?.let { ObjectFacts.moment(it, now).text() } ?: entry.deployedAt ?: stringResource(R.string.argo_unknown))
        entry.initiatedBy?.let { by -> (if (by.automated) stringResource(R.string.argo_history_automated) else by.username?.takeIf { it.isNotEmpty() })?.let { Fact(stringResource(R.string.argo_history_by), it) } }
      }
      val sources = Argo.sources(entry)
      if (sources.isEmpty()) entry.revision?.let { revision -> RevisionCard(null, revision) }
      sources.forEach { line -> RevisionCard(line, line.revision, remember(history, entry, line) { Argo.compared(history, entry, line) }) }
      if (reason != null) Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (onAutoSyncOff != null) FilledTonalButton(onClick = onAutoSyncOff, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.write_argo_auto_sync_off)) }
      Button(onClick = onRollback, enabled = reason == null, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.write_rollback)) }
      TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

@Composable
private fun Fact(label: String, value: String) {
  Column {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Selectable { Text(value, style = MaterialTheme.typography.bodyMedium) }
  }
}

/** A deployed revision in full with the source it is of, a button that copies it, and one that opens what came in since the sync before when it can be [compared]. */
@Composable
private fun RevisionCard(line: ArgoSourceLine?, revision: String?, compared: ArgoCompared? = null) {
  val context = LocalContext.current
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
    Column {
      Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Selectable(Modifier.weight(1f).padding(vertical = 12.dp)) {
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            line?.source?.let { s ->
              Text(Logins.hidden(s.repoURL), fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
              Text(listOfNotNull(s.path ?: s.chart, s.targetRevision, s.ref?.let { stringResource(R.string.argo_source_ref, it) }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(revision ?: stringResource(R.string.argo_unknown), fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
          }
        }
        line?.source?.let { Argo.web(it, revision) }?.let { url -> OpenInBrowser(url) { openBrowser(context, it) } }
        if (revision != null) CopyButton(stringResource(R.string.argo_revision)) { revision }
      }
      if (compared != null) TextButton(onClick = { openBrowser(context, compared.url) }) { Text(stringResource(R.string.argo_changes_since, compared.before)) }
    }
  }
}

/** How many lines of the last sync's message show before it is unfolded. */
private const val MESSAGE_LINES = 3
