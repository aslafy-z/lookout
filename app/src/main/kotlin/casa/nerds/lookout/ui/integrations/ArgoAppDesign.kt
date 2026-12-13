package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Source
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoAppView
import casa.nerds.lookout.integrations.ArgoConditions
import casa.nerds.lookout.integrations.ArgoOperation
import casa.nerds.lookout.integrations.ArgoTold
import casa.nerds.lookout.integrations.SyncBlock
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.StatusPill
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.healthOf
import casa.nerds.lookout.ui.resources.Look
import casa.nerds.lookout.ui.resources.Managed
import casa.nerds.lookout.ui.resources.ManagedFilter
import casa.nerds.lookout.ui.resources.ResourcesDesign
import casa.nerds.lookout.ui.resources.ResourcesSummaryRow
import casa.nerds.lookout.ui.resources.resourcesDigest
import java.time.Instant

/**
 * The Overview of an Argo CD app in the looks of design/managed-resources, in the order a person
 * asks: what is wrong (the state line, Argo CD's conditions folded to one line each, the orphan
 * warning opening the orphans), the resources that need a look (a row to the Resources tab, or
 * a digest of them in [Look.C]), how the last sync went, where the app comes from, its project
 * and its history. The images and the two resource lists leave the Overview: the Resources tab
 * holds the one list, a workload's page its images.
 */
internal fun LazyListScope.designItems(
  a: ArgoApp,
  v: ArgoAppView,
  told: ArgoTold?,
  health: String?,
  block: SyncBlock?,
  project: (@Composable () -> Unit)?,
  managed: Managed?,
  openResources: (ManagedFilter) -> Unit,
  navigate: (NavKey) -> Unit,
  now: Instant,
  onHistory: (Long) -> Unit,
) {
  val busy = a.busy && told?.sync?.stage?.running != true
  if (a.autoSync || busy || health != null || block != null) {
    item(key = "argo-state") {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (a.autoSync || busy) {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (a.autoSync) StatusPill(stringResource(R.string.argo_auto_sync), null)
            if (busy) StatusPill(stringResource(R.string.argo_busy), Health.WARN)
          }
        }
        health?.let { Selectable { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
        block?.let { WindowLine(it) }
      }
    }
  }
  val orphans = managed?.counts?.get(ManagedFilter.ORPHANED) ?: 0
  itemsIndexed(v.conditions, key = { i, _ -> "argo-c-$i" }) { _, c ->
    val notice = ArgoConditions.notice(c, now)
    // The orphan warning opens the orphans Lookout found in the app's namespace.
    if (c.type == "OrphanedResourceWarning" && orphans > 0) {
      NoticeView(notice.copy(fixes = listOf(Fix.OPEN), source = Source("orphans", txt(R.string.managed_orphans_open, orphans))), fixes = mapOf(Fix.OPEN to { openResources(ManagedFilter.ORPHANED) }), folded = true)
    } else {
      NoticeView(notice, folded = true)
    }
  }
  managed?.let { m ->
    if (ResourcesDesign.look == Look.C) {
      resourcesDigest(m, null, navigate, openResources)
    } else {
      item(key = "argo-managed") {
        Column {
          SectionTitle(stringResource(R.string.argo_resources, m.owned.size))
          ResourcesSummaryRow(m, openResources)
        }
      }
    }
  }
  // While a sync runs the block above tells it.
  a.status.operationState?.takeIf { told?.sync == null }?.let { op ->
    item(key = "argo-op-title") { SectionTitle(stringResource(R.string.managed_last_sync), trailing = Argo.operationCopy(op)?.let { message -> { CopyButton(stringResource(R.string.argo_last_op)) { message } } }) }
    item(key = "argo-op") { LastSync(op, v.failed, now) { openResources(ManagedFilter.SYNC_FAILED) } }
  }
  item(key = "argo-sources") { SectionTitle(if (v.sources.size > 1) stringResource(R.string.argo_sources, v.sources.size) else stringResource(R.string.managed_source_title)) }
  itemsIndexed(v.sources, key = { i, _ -> "argo-s-$i" }) { _, s -> SourceCard(s) }
  project?.let { row -> item(key = "argo-project") { row() } }
  if (v.history.isNotEmpty()) {
    item(key = "argo-history") { SectionTitle(stringResource(R.string.argo_history)) }
    itemsIndexed(v.history, key = { i, _ -> "argo-h-$i" }) { _, h -> HistoryRow(h, current = h === v.history.first(), now) { onHistory(h.id) } }
  }
  if (a.autoSync) item(key = "argo-hint") { Text(stringResource(R.string.argo_rollback_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

/**
 * How the last sync ended, as flat lines under its title: its phase and when, Argo CD's message
 * cut to three lines, and, when it failed on some resources, a row that opens them on the
 * Resources tab.
 */
@Composable
private fun LastSync(op: ArgoOperation, failed: Int, now: Instant, onFailed: () -> Unit) {
  val phase = op.phase ?: stringResource(R.string.argo_unknown)
  val at = (op.finishedAt ?: op.startedAt)?.let { runCatching { Instant.parse(it) }.getOrNull() }
  Column(Modifier.fillMaxWidth()) {
  Column(Modifier.fillMaxWidth().padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      HealthGlyph(healthOf(op.phase))
      Text(listOf(phase, agoPhrase(at, now)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
    }
    op.message?.takeIf { it.isNotBlank() }?.let { Selectable { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis) } }
  }
  if (failed > 0) {
    ListRow(
      onClick = onFailed,
      leading = { HealthGlyph(Health.FAIL) },
      trailing = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp).size(20.dp)) },
    ) {
      Text(stringResource(R.string.managed_last_sync_failed, failed), style = MaterialTheme.typography.bodyMedium)
    }
  }
  }
}
