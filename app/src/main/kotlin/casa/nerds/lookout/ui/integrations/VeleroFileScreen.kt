package casa.nerds.lookout.ui.integrations

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.FilterChip
import casa.nerds.lookout.ui.components.TextButton
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.integrations.VeleroFetched
import casa.nerds.lookout.integrations.VeleroFile
import casa.nerds.lookout.integrations.VeleroFiles
import casa.nerds.lookout.integrations.VeleroWrites
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.LocalDock
import casa.nerds.lookout.navigation.VeleroFileKey
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.reason
import casa.nerds.lookout.ui.components.rememberActionsOff
import casa.nerds.lookout.ui.logs.LogLine
import casa.nerds.lookout.ui.logs.DockTitle
import casa.nerds.lookout.ui.logs.LogPane
import casa.nerds.lookout.ui.objects.ConfirmWrite
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.components.text
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/**
 * A file Velero keeps of a backup or a restore, as the page of that object last read it: a log in
 * the log view (filter, errors, copy, share), what a backup holds by kind and namespace with its
 * volumes, or the errors and warnings of a run. Nothing is read here: the page asks Velero for
 * the file, through the write path, and this screen shows what that read. From what a backup
 * holds, one namespace or one kind of it is put back, and the page of its Restore opens.
 */
@Composable
fun VeleroFileScreen(key: VeleroFileKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val file = key.file
  val files by
    produceState<Map<VeleroFile, VeleroFetched>>(emptyMap(), file) {
      val data = app.currentData() ?: return@produceState
      val shown = setOf(file, file.copy(target = VeleroFiles.BACKUP_VOLUME_INFOS))
      // A cleared cache (another Act as) takes what was read before it.
      data.generation.collectLatest {
        value = emptyMap()
        data.velero.files.collect { read -> value = VeleroFiles.onScreen(value, read, shown) }
      }
    }
  val fetched = files[file]
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val title =
      when (file.target) {
        in VeleroFiles.LOGS -> stringResource(R.string.velero_file_logs)
        VeleroFiles.BACKUP_RESOURCE_LIST -> stringResource(R.string.velero_file_contents)
        else -> stringResource(R.string.velero_file_results)
      }
    // In the dock the title of a log shares the row of the dock's controls.
    val docked = LocalDock.current?.expanded == false && fetched != null && file.target in VeleroFiles.LOGS
    val about = "${file.ownerKind} · ${file.owner}"
    if (!docked) ScreenHeader(title, about, onBack, subtitleIsData = true)
    when {
      fetched == null -> Text(stringResource(R.string.velero_file_gone), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
      file.target in VeleroFiles.LOGS -> VeleroLog(file, fetched, Modifier.weight(1f), head = if (docked) { { DockTitle(title, about) } } else null)
      file.target == VeleroFiles.BACKUP_RESOURCE_LIST -> VeleroContents(file, fetched, files[file.copy(target = VeleroFiles.BACKUP_VOLUME_INFOS)], Modifier.weight(1f), navigate)
      else -> VeleroResults(fetched, Modifier.weight(1f))
    }
  }
}

/** A log of Velero, one line per entry: logrus writes logfmt, which the log view reads into level, message and fields. */
@Composable
private fun VeleroLog(file: VeleroFile, fetched: VeleroFetched, modifier: Modifier, head: (@Composable () -> Unit)? = null) {
  var filter by rememberSaveable { mutableStateOf("") }
  val lines by produceState(emptyList<LogLine>(), fetched) { value = withContext(Dispatchers.Default) { fetched.text.lineSequence().filter { it.isNotBlank() }.map(LogLine::plain).toList() } }
  Column(modifier) {
    if (fetched.cut) Text(stringResource(R.string.velero_file_cut), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
    LogPane(
      lines = lines,
      filter = filter,
      onFilter = { filter = it },
      loading = false,
      error = null,
      follow = false,
      onFollow = null,
      modifier = Modifier.weight(1f),
      followEnabled = false,
      empty = stringResource(R.string.velero_file_empty),
      exportName = listOf(file.owner, file.target),
      head = head,
    )
  }
}

/**
 * What a backup holds, by kind then namespace, with a filter over kinds, namespaces and names,
 * then its volumes. A namespace picked in the chips cuts it to that one, which can then be put
 * back whole, or one kind of it.
 */
@Composable
private fun VeleroContents(file: VeleroFile, fetched: VeleroFetched, volumes: VeleroFetched?, modifier: Modifier, navigate: (NavKey) -> Unit) {
  var filter by rememberSaveable { mutableStateOf("") }
  var only by rememberSaveable { mutableStateOf<String?>(null) }
  var asking by remember { mutableStateOf<VeleroWrites.Restore?>(null) }
  val app = LocalContext.current.applicationContext as LookoutApplication
  // The cluster this list was read from: a restore goes there and nowhere else.
  val cluster = remember { app.clusters.selected.value }
  val off = rememberActionsOff(cluster = cluster)
  val everything = remember(fetched) { runCatching { VeleroFiles.resourceList(fetched.text) }.getOrDefault(emptyList()) }
  val namespaces = remember(everything) { VeleroFiles.namespaces(everything) }
  val all = remember(everything, only) { only?.let { VeleroFiles.within(everything, it) } ?: everything }
  val kinds = remember(all, filter) { VeleroFiles.filter(all, filter) }
  val disks = remember(volumes) { volumes?.let { runCatching { VeleroFiles.volumes(it.text) }.getOrNull() }.orEmpty() }
  val restore = { namespace: String, resource: String? -> asking = VeleroWrites.Restore(file.namespace, file.owner, "", only = namespace, resource = resource).askedAt(Instant.now()) }
  Column(modifier) {
    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
      InsetField(filter, { filter = it }, Modifier.fillMaxWidth(), placeholder = stringResource(R.string.velero_contents_filter))
      LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(namespaces, key = { it }) { ns -> FilterChip(selected = only == ns, onClick = { only = ns.takeIf { it != only } }, label = { Text(ns, fontFamily = Mono) }) }
      }
      LazyColumn(if (only == null) Modifier.weight(1f).navigationBarsPadding() else Modifier.weight(1f)) {
        item { SectionTitle(pluralStringResource(R.plurals.velero_contents_objects, all.sumOf { it.count }, all.sumOf { it.count })) }
        items(kinds, key = { "${it.apiVersion}/${it.kind}" }) { kind ->
          KindOfBackup(kind)
          // The button takes every object of the kind: not under a list the filter cut.
          val whole = all.any { it.apiVersion == kind.apiVersion && it.kind == kind.kind && it.count == kind.count }
          only?.takeIf { whole }?.let { ns -> RestoreKind(kind.kind, enabled = off == null) { restore(ns, VeleroFiles.resource(kind, cluster?.let(app::data)?.catalog?.last?.value?.value)) } }
          Hairline()
        }
        if (disks.isNotEmpty()) {
          item { SectionTitle(stringResource(R.string.velero_contents_volumes)) }
          itemsIndexed(disks, key = { i, v -> "volume/$i/${v.claim}" }) { _, v ->
            VolumeOfBackup(v)
            Hairline()
          }
        }
      }
    }
    only?.let { ns -> ActionBar(listOf(PageAction(stringResource(R.string.velero_contents_restore, ns), ActionRole.CHANGE, enabled = off == null) { restore(ns, null) }), reason = off?.reason()) }
  }
  asking?.let { action ->
    if (cluster == null) return@let
    ConfirmWrite(action, null, app.data(cluster)::write, cluster) { done ->
      asking = null
      if (done != null) navigate(action.made.key)
    }
  }
}

/** The objects of one kind a backup holds, by namespace. */
@Composable
private fun KindOfBackup(kind: VeleroFiles.KindContents) {
  Column(Modifier.padding(vertical = 8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Selectable(Modifier.weight(1f)) { Text(kind.kind, fontFamily = Mono, style = MaterialTheme.typography.titleMedium) }
      Text(pluralStringResource(R.plurals.velero_contents_count, kind.count, kind.count, kind.apiVersion), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    kind.namespaces.forEach { (ns, names) ->
      Text(
        if (ns.isEmpty()) stringResource(R.string.velero_contents_cluster, names.size) else stringResource(R.string.velero_contents_namespace, ns, names.size),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
      )
      Selectable { Text(names.joinToString("\n"), fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
    }
  }
}

/** Puts back every object of [kind] in the namespace picked, or says why that kind does not come back alone. */
@Composable
private fun RestoreKind(kind: String, enabled: Boolean, onRestore: () -> Unit) {
  if (VeleroWrites.standsAlone(kind)) TextButton(onClick = onRestore, enabled = enabled) { Text(stringResource(R.string.velero_contents_restore, kind)) }
  else Text(stringResource(R.string.velero_contents_with_files), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
}

/** A volume of a backup: its claim, and how its files were copied. */
@Composable
private fun VolumeOfBackup(v: VeleroFiles.Volume) {
  Column(Modifier.padding(vertical = 8.dp)) {
    Selectable { Text(v.claim, fontFamily = Mono, style = MaterialTheme.typography.titleSmall) }
    Selectable {
      Text(
        listOfNotNull(v.method, v.result, if (v.moved) stringResource(R.string.velero_contents_moved) else null, v.skipped?.let { stringResource(R.string.velero_contents_skipped, it) }, v.snapshot).joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = if (v.result == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** The errors and warnings of a backup or a restore, each by part: Velero's own, the cluster's, then each namespace's. */
@Composable
private fun VeleroResults(fetched: VeleroFetched, modifier: Modifier) {
  val results = remember(fetched) { runCatching { VeleroFiles.results(fetched.text) }.getOrNull() ?: VeleroFiles.Results(emptyList(), emptyList()) }
  LazyColumn(modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
    for ((title, parts, error) in listOf(Triple(R.string.velero_results_errors, results.errors, true), Triple(R.string.velero_results_warnings, results.warnings, false))) {
      item { SectionTitle(stringResource(title, parts.sumOf { it.messages.size })) }
      if (parts.isEmpty()) item { EmptyNote(stringResource(if (error) R.string.velero_results_no_errors else R.string.velero_results_no_warnings)) }
      items(parts) { part ->
        Column(Modifier.padding(vertical = 8.dp)) {
          Text(part.scope.text(), style = MaterialTheme.typography.labelLarge)
          Selectable {
            Text(part.messages.joinToString("\n"), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
          }
        }
        Hairline()
      }
    }
  }
}
