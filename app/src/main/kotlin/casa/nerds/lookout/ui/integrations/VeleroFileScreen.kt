package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.rememberSheetState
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
import casa.nerds.lookout.kube.VeleroFetched
import casa.nerds.lookout.kube.VeleroFile
import casa.nerds.lookout.kube.VeleroFiles
import casa.nerds.lookout.navigation.VeleroFileKey
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.logs.LogLine
import casa.nerds.lookout.ui.logs.DockTitle
import casa.nerds.lookout.ui.logs.LogPane
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.components.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/**
 * A file Velero keeps of a backup or a restore, as the page of that object last read it: a log in
 * the log view (filter, errors, copy, share), what a backup holds by kind and namespace with its
 * volumes, or the errors and warnings of a run. Nothing is read here: the page asks Velero for
 * the file, through the write path, and this screen shows what that read.
 */
@Composable
fun VeleroFileScreen(key: VeleroFileKey, onBack: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val file = key.file
  val files by
    produceState<Map<VeleroFile, VeleroFetched>>(emptyMap(), file) {
      val data = app.currentData() ?: return@produceState
      val shown = setOf(file, file.copy(target = VeleroFiles.BACKUP_VOLUME_INFOS))
      // A cleared cache (another Act as) takes what was read before it.
      data.generation.collectLatest {
        value = emptyMap()
        data.veleroFiles.collect { read -> value = VeleroFiles.onScreen(value, read, shown) }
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
      file.target == VeleroFiles.BACKUP_RESOURCE_LIST -> VeleroContents(fetched, files[file.copy(target = VeleroFiles.BACKUP_VOLUME_INFOS)], Modifier.weight(1f))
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

/** What a backup holds, by kind then namespace, with a filter over kinds, namespaces and names, then its volumes. */
@Composable
private fun VeleroContents(fetched: VeleroFetched, volumes: VeleroFetched?, modifier: Modifier) {
  var filter by rememberSaveable { mutableStateOf("") }
  val all = remember(fetched) { runCatching { VeleroFiles.resourceList(fetched.text) }.getOrDefault(emptyList()) }
  val kinds = remember(all, filter) { VeleroFiles.filter(all, filter) }
  val disks = remember(volumes) { volumes?.let { runCatching { VeleroFiles.volumes(it.text) }.getOrNull() }.orEmpty() }
  Column(modifier.padding(horizontal = 16.dp)) {
    InsetField(filter, { filter = it }, Modifier.fillMaxWidth(), placeholder = stringResource(R.string.velero_contents_filter))
    LazyColumn(Modifier.weight(1f).navigationBarsPadding()) {
      item { SectionTitle(pluralStringResource(R.plurals.velero_contents_objects, all.sumOf { it.count }, all.sumOf { it.count })) }
      items(kinds, key = { "${it.apiVersion}/${it.kind}" }) { kind ->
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
        Hairline()
      }
      if (disks.isNotEmpty()) {
        item { SectionTitle(stringResource(R.string.velero_contents_volumes)) }
        items(disks, key = { "volume/${it.claim}" }) { v ->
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
          Hairline()
        }
      }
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

/**
 * What a read-only cluster offers in place of reading a file of Velero: Lookout creates nothing
 * there, and the velero command line reads the same file.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VeleroCommandSheet(file: VeleroFile, onDone: () -> Unit) {
  val command = VeleroFiles.command(file)
  Sheet(onDismissRequest = onDone, sheetState = rememberSheetState()) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      SheetTitle(stringResource(R.string.velero_command_title))
      Text(stringResource(R.string.velero_command_read_only), style = MaterialTheme.typography.bodyMedium)
      Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
          Selectable(Modifier.weight(1f)) { Text(command, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
          CopyButton(stringResource(R.string.velero_command_copy)) { command }
        }
      }
    }
  }
}
