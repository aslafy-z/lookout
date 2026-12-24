package casa.nerds.lookout.ui.intake

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.cloud.CloudProvider
import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.intake.Incoming
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.Caution
import casa.nerds.lookout.ui.components.Details
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.dropsSelectionOnTapOutside
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import casa.nerds.lookout.store.KubeImport
import casa.nerds.lookout.store.TalosImport

/**
 * The config that came from another app or a scan and waits, shown to its owner once the app is
 * [open] to them: what it holds, then Add. Closing the sheet forgets it. The [firstRun] shows a
 * kubeconfig on a page of its own.
 */
@Composable
fun IncomingConfig(open: Boolean, firstRun: Boolean) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val incoming by app.intake.pending.collectAsStateWithLifecycle()
  val waiting = incoming ?: return
  val preview by produceState<ConfigPreview?>(null, waiting) {
    value = waiting.refusal?.let { ConfigPreview.Refused(it) } ?: withContext(Dispatchers.Default) { ConfigPreview.of(waiting.text.orEmpty()) }
  }
  val shown = preview ?: return
  // Keyed by what came in: a config that comes while the sheet of the last one is open gets a sheet of its own.
  if (open && !(firstRun && shown is ConfigPreview.Kube)) key(waiting) { ImportSheet(waiting, shown) { app.intake.pending.compareAndSet(waiting, null) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportSheet(incoming: Incoming, preview: ConfigPreview, onClose: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val talosConfigs by app.talos.configs.collectAsStateWithLifecycle()
  // How many contexts were added, once they were.
  var added by remember { mutableStateOf<Int?>(null) }
  var failure by remember { mutableStateOf<Txt?>(null) }
  var busy by remember { mutableStateOf(false) }
  val pairWith = incoming.cluster ?: selected?.key

  fun add(store: suspend () -> List<String>) {
    busy = true
    scope.launch {
      try {
        added = store().size
      } catch (e: Exception) {
        failure = e.txt()
      }
      busy = false
    }
  }

  Sheet(onDismissRequest = onClose, sheetState = rememberSheetState()) {
    Column(Modifier.dropsSelectionOnTapOutside().padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      val count = added
      when {
        count != null -> {
          val done =
            when (preview) {
              is ConfigPreview.Talos -> R.plurals.fleet_talos_imported
              is ConfigPreview.Aws -> R.plurals.aws_imported
              else -> R.plurals.fleet_imported
            }
          Text(pluralStringResource(done, count, count), style = MaterialTheme.typography.headlineSmall)
          MainButton(stringResource(R.string.oidc_close), onClick = onClose)
        }
        preview is ConfigPreview.Refused -> {
          Text(stringResource(R.string.import_title_refused), style = MaterialTheme.typography.headlineSmall)
          Selectable {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(preview.why.text(), style = MaterialTheme.typography.bodyMedium)
              preview.fix?.let { Consequence(it.text()) }
            }
          }
          // The parser's own words, for the one who wrote the file.
          preview.detail?.let { Details(listOf(it)) }
          MainButton(stringResource(R.string.drain_close), onClick = onClose)
        }
        preview is ConfigPreview.Kube -> {
          val plan = remember(clusters, preview) { KubeImport.plan(clusters, preview.servers) }
          Text(stringResource(R.string.import_title_kube), style = MaterialTheme.typography.headlineSmall)
          Consequence(
            when {
              plan.known.isEmpty() -> stringResource(R.string.settings_add_text)
              plan.added.isEmpty() -> stringResource(R.string.import_replaces_kube)
              else -> stringResource(R.string.import_replaces_some_kube, plan.known.joinToString(", "))
            }
          )
          // Asked for on the page of a cluster, for that cluster.
          clusters.firstOrNull { it.key == incoming.cluster && !plan.takes(it) }?.let { Caution(txt(R.string.import_misses, clusterName(it), it.address ?: it.context)) }
          preview.note?.let { Consequence(it.text()) }
          preview.routes?.let { Consequence(it.text()) }
          // Held as they were when the sheet came: once added, the stored ones are the same as these.
          val readOnly by app.clusters.readOnly.collectAsStateWithLifecycle()
          val namesakes =
            plan.namesakes.mapValues { (_, same) ->
              val servers = same.mapNotNull { it.address }.distinct().joinToString(", ").ifEmpty { "?" }
              txt(if (same.any { it.key in readOnly }) R.string.import_namesake_read_only else R.string.import_namesake, servers)
            }
          Contexts(preview.contexts, remember(preview) { preview.changes(clusters) }, namesakes)
          failure?.let { Failure(it) }
          MainButton(stringResource(R.string.import_add), enabled = !busy) { add { app.importKubeconfig(preview.text) } }
          TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
        }
        preview is ConfigPreview.Talos -> {
          val replaces = TalosImport.plan(talosConfigs, preview.contexts.associate { it.name to it.where?.split(", ").orEmpty() }).replaced.isNotEmpty()
          val paired = clusters.firstOrNull { it.key == pairWith }?.let { clusterName(it) }
          Text(stringResource(R.string.import_title_talos), style = MaterialTheme.typography.headlineSmall)
          Consequence(listOfNotNull(stringResource(if (replaces) R.string.import_replaces_talos else R.string.settings_add_text), paired?.let { stringResource(R.string.import_pairs, it) }).joinToString(" "))
          Contexts(preview.contexts)
          failure?.let { Failure(it) }
          MainButton(stringResource(R.string.import_add), enabled = !busy) { add { app.importTalosconfig(preview.text, pairWith) } }
          TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
        }
        preview is ConfigPreview.Aws -> {
          val stored by app.awsProfiles.config.collectAsStateWithLifecycle()
          val replaces = stored?.let { (preview.config.hasConfig && it.hasConfig) || (preview.config.hasCredentials && it.hasCredentials) } == true
          // The EKS cluster whose sign-in asked for this file, signed in once it is stored.
          val asking = clusters.firstOrNull { it.key == incoming.cluster && it.cloud == CloudProvider.EKS }
          Text(stringResource(R.string.import_title_aws), style = MaterialTheme.typography.headlineSmall)
          Consequence(stringResource(if (replaces) R.string.import_replaces_aws else R.string.import_aws_text))
          if (preview.keys > 0) Consequence(pluralStringResource(R.plurals.import_aws_keys, preview.keys, preview.keys))
          preview.note?.let { Consequence(it.text()) }
          Contexts(preview.contexts)
          failure?.let { Failure(it) }
          MainButton(stringResource(R.string.import_add), enabled = !busy) {
            add {
              app.awsProfiles.import(preview.config)
              asking?.let {
                if (it.key !in app.cloudToAsk.value) app.cloudToAsk.value += it.key
                onClose()
              }
              preview.config.names
            }
          }
          TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
        }
      }
    }
  }
}

@Composable
private fun Consequence(text: String) {
  Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * The contexts of the config, each with where it leads or what keeps it from working and the fix,
 * what to know of the way there, what of it is not as stored ([changes], by name), and the stored
 * cluster of that name on another server ([namesakes]); they scroll so the buttons stay in view.
 */
@Composable
private fun androidx.compose.foundation.layout.ColumnScope.Contexts(lines: List<ConfigPreview.Line>, changes: Map<String, List<Txt>> = emptyMap(), namesakes: Map<String, Txt> = emptyMap()) {
  Selectable(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
    FlatRows(lines) { line ->
      Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(line.name, fontFamily = Mono, style = MaterialTheme.typography.titleMedium)
        (line.route ?: line.about)?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium) }
        line.where?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        changes[line.name]?.let { Caution(txt(R.string.way_changes, it.joined(", "))) }
        namesakes[line.name]?.let { Caution(it) }
        line.way?.cautions?.forEach { Caution(it) }
        line.way?.told?.forEach { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        line.problem?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        line.fix?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
    }
  }
}

@Composable
private fun Failure(why: Txt) {
  Selectable { Text(why.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun MainButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
  Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(label) }
}
