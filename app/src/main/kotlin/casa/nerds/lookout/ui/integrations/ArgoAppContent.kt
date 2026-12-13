package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.data.ActionsOff
import casa.nerds.lookout.integrations.ArgoConditions
import casa.nerds.lookout.ui.components.NoticeView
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
import casa.nerds.lookout.integrations.ArgoHistory
import casa.nerds.lookout.integrations.ArgoImage
import casa.nerds.lookout.integrations.ArgoOperation
import casa.nerds.lookout.integrations.ArgoProjects
import casa.nerds.lookout.integrations.SyncBlock
import casa.nerds.lookout.integrations.ArgoSourceLine
import casa.nerds.lookout.navigation.ObjectKey
import androidx.compose.ui.platform.LocalContext
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.kube.ImageRef
import casa.nerds.lookout.page.Copies
import casa.nerds.lookout.ui.components.openBrowser
import casa.nerds.lookout.ui.objects.OpenInBrowser
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.clock
import casa.nerds.lookout.ui.components.healthOf
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.ui.objects.WorkloadPods
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import casa.nerds.lookout.integrations.ArgoFollow
import casa.nerds.lookout.integrations.ArgoProgress
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.ui.objects.ResourcesRow

private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

/**
 * The Overview of an Argo CD app's page, above the sections every object has: the operation
 * under way and whether auto-sync is on, what its health check says, whether its project's sync
 * windows keep it from syncing now, its project, what Argo CD says is wrong, its sources, the
 * images it runs (each pinned to the digest its pods run, from the pods of its workloads), a row
 * to the Resources tab that counts what it manages and what needs a look ([managed], once worked
 * out; [openResources] opens the tab on a filter), and its history. Copy is offered for what a person pastes elsewhere (a
 * revision, an image, an error), never for a warning or a sync that went well. What is
 * under way ([follow]: a refresh asked from the page, an operation) leads it. Its two
 * states are the page's headline. The AppProjects of the app's project name are read here. A
 * history row opens a sheet whose Rollback hands the entry to [onRollback]; [readOnly] dims it
 * with the reason.
 */
@Composable
internal fun argoAppOverview(a: ArgoApp, v: ArgoAppView, readOnly: Boolean, follow: ArgoFollow, navigate: (NavKey) -> Unit, managed: Managed?, openResources: (ManagedFilter) -> Unit, onRollback: (ArgoHistory) -> Unit): DesignedOverview {
  // The project lives in Argo CD's namespace, which may not be the app's: it is looked up by name.
  val projectName = a.spec.project
  val projects =
    rememberRead("argo-project|$projectName") { if (projectName.isEmpty()) null else versionOf(ArgoProjects.GROUP, ArgoProjects.KIND)?.let { kube().raw(ArgoProjects.namedPath(it, projectName)) } }
      ?.let { it.collectOnPage().value.value }
  val podNamespaces = Argo.podNamespaces(a)
  val pods =
    if (podNamespaces.isEmpty()) null
    else
      rememberRead("argo-pods|${podNamespaces.joinToString(",")}", poll = ClusterData.WORKLOAD_POLL) {
          // A namespace whose pods cannot be read leaves its images without digests; the others keep theirs.
          coroutineScope { podNamespaces.map { ns -> async { WorkloadPods.readOrNone { kube().listPods(ns).items }.pods.orEmpty() } }.awaitAll().flatten() }
        }
        ?.let { it.collectOnPage().value.value }
  val images = remember(a, pods) { Argo.images(a, pods.orEmpty()) }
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
      // The block above tells an operation under way: the pill does not repeat it.
      val busy = a.busy && told?.sync?.stage?.running != true
      if (a.autoSync || busy || health != null || block != null) {
        item(key = "argo-state") {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (a.autoSync || busy) {
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // A setting, not a state: no glyph.
                if (a.autoSync) StatusPill(stringResource(R.string.argo_auto_sync), null)
                if (busy) StatusPill(stringResource(R.string.argo_busy), Health.WARN)
              }
            }
            health?.let { Selectable { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
            block?.let { WindowLine(it) }
          }
        }
      }
      project?.let { p -> item(key = "argo-project") { ProjectRow(p.name) { navigate(ObjectKey(ArgoProjects.KIND, p.namespace, p.name, ArgoProjects.GROUP)) } } }
      itemsIndexed(v.conditions, key = { i, _ -> "argo-c-$i" }) { _, c -> NoticeView(ArgoConditions.notice(c, now)) }
      if (v.sources.size > 1) item(key = "argo-sources") { SectionTitle(stringResource(R.string.argo_sources, v.sources.size)) }
      itemsIndexed(v.sources, key = { i, _ -> "argo-s-$i" }) { _, s -> SourceCard(s) }
      if (images.isNotEmpty()) {
        item(key = "argo-images") { SectionTitle(stringResource(R.string.argo_images, images.size)) }
        itemsIndexed(images, key = { _, i -> "argo-i-${i.image}|${i.digest}" }) { _, i -> ImageRow(i) }
      }
      a.status.operationState?.takeIf { told?.sync == null }?.let { op -> item(key = "argo-op") { OperationCard(op, now) } }
      // What it manages, with what the last sync did to each, is on the Resources tab: the Overview leads there.
      managed?.let { m -> item(key = "argo-resources") { ResourcesRow(m, stringResource(R.string.argo_resources_none), openResources) } }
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
            readOnly -> (rememberActionsOff() ?: ActionsOff.READ_ONLY).reason()
            a.autoSync -> stringResource(R.string.argo_rollback_hint)
            a.busy -> stringResource(R.string.argo_rollback_busy)
            Argo.sources(entry).isEmpty() -> stringResource(R.string.argo_rollback_no_source)
            else -> null
          }
        HistorySheet(entry, reason, now, onDismiss = { opened = null }) {
          opened = null
          onRollback(entry)
        }
      }
    },
  )
}

/** Why the project's sync windows keep the app from syncing now, in a sentence. */
@Composable
private fun WindowLine(block: SyncBlock) {
  val words =
    when {
      block.byDeny && block.manual -> R.string.argo_app_window_deny_manual
      block.byDeny -> R.string.argo_app_window_deny
      block.manual -> R.string.argo_app_window_outside_manual
      else -> R.string.argo_app_window_outside
    }
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    HealthGlyph(Health.WARN, size = 10.dp)
    Text(stringResource(words), style = MaterialTheme.typography.bodySmall)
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
          Text(s.repoURL, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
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

/** How the last operation ended, when, and what Argo CD said of it. */
@Composable
private fun OperationCard(op: ArgoOperation, now: Instant) {
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
      Column(Modifier.weight(1f).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(stringResource(R.string.argo_last_op), style = MaterialTheme.typography.labelLarge)
          StatusPill(op.phase ?: stringResource(R.string.argo_unknown), healthOf(op.phase))
          Text(agoPhrase(instant(op.finishedAt ?: op.startedAt), now), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        op.message?.takeIf { it.isNotBlank() }?.let { Selectable { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
      }
      Argo.operationCopy(op)?.let { message -> CopyButton(stringResource(R.string.argo_operation_copy)) { message } }
    }
  }
}

/** One image the app runs, its digest under it cut short, and the copy menu of an image: its name, with its tag, with its digest, the digest. */
@Composable
private fun ImageRow(i: ArgoImage) {
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Selectable(Modifier.weight(1f).padding(vertical = 4.dp)) {
      Column {
        Text(i.image, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
        i.digest?.takeIf { '@' !in i.image }?.let { Text(Argo.short(it), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
    }
    CopyMenu(stringResource(R.string.argo_image), Copies.image(ImageRef.parse(i.image).at(i.digest)), preview = true)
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
 * One sync of the history in full: when, who asked, and each source with its revision, all
 * copyable. Rollback is dimmed with [reason] when it cannot run.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun HistorySheet(entry: ArgoHistory, reason: String?, now: Instant, onDismiss: () -> Unit, onRollback: () -> Unit) {
  Sheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(stringResource(R.string.argo_history_title, entry.id), style = MaterialTheme.typography.headlineSmall)
      val deployed = instant(entry.deployedAt)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Fact(stringResource(R.string.argo_history_deployed), deployed?.let { "${clock(it)} (${agoPhrase(it, now)})" } ?: entry.deployedAt ?: stringResource(R.string.argo_unknown))
        entry.initiatedBy?.let { by -> (if (by.automated) stringResource(R.string.argo_history_automated) else by.username?.takeIf { it.isNotEmpty() })?.let { Fact(stringResource(R.string.argo_history_by), it) } }
      }
      val sources = Argo.sources(entry)
      if (sources.isEmpty()) entry.revision?.let { revision -> RevisionCard(null, revision) }
      sources.forEach { line -> RevisionCard(line, line.revision) }
      if (reason != null) Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

/** A deployed revision in full with the source it is of, and a button that copies the revision. */
@Composable
private fun RevisionCard(line: ArgoSourceLine?, revision: String?) {
  val context = LocalContext.current
  Surface(shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Selectable(Modifier.weight(1f).padding(vertical = 12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          line?.source?.let { s ->
            Text(s.repoURL, fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
            Text(listOfNotNull(s.path ?: s.chart, s.targetRevision, s.ref?.let { stringResource(R.string.argo_source_ref, it) }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          Text(revision ?: stringResource(R.string.argo_unknown), fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
        }
      }
      line?.source?.let { Argo.web(it, revision) }?.let { url -> OpenInBrowser(url) { openBrowser(context, it) } }
      if (revision != null) CopyButton(stringResource(R.string.argo_revision)) { revision }
    }
  }
}
