package casa.nerds.lookout.ui.intake

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.intake.ConfigPreview
import casa.nerds.lookout.intake.Incoming
import casa.nerds.lookout.kube.Kubeconfig
import casa.nerds.lookout.navigation.LocalClusterSwitch
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.Caution
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.clusterName
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.onboarding.EditDialog
import casa.nerds.lookout.ui.onboarding.FoundCluster
import casa.nerds.lookout.ui.onboarding.FoundRow
import casa.nerds.lookout.ui.onboarding.SharedCautions
import casa.nerds.lookout.ui.onboarding.StartReadOnly
import casa.nerds.lookout.ui.onboarding.readNamespaces
import casa.nerds.lookout.ui.onboarding.sharedOf
import casa.nerds.lookout.ui.settings.PhoneIdentityLink
import casa.nerds.lookout.ui.settings.TriedRow
import casa.nerds.lookout.ui.settings.rememberTried
import kotlinx.coroutines.launch

/**
 * The clusters of a kubeconfig, ticked, as the first run lists them ([FoundRow]): what is unticked is not stored, and
 * leaves the cluster it already is on this device as it was. Then what was added ([Imported]).
 */
@Composable
internal fun ColumnScope.KubeImportSheet(incoming: Incoming, preview: ConfigPreview.Kube, onClose: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val scope = rememberCoroutineScope()
  val clusters by app.clusters.clusters.collectAsStateWithLifecycle()
  val readOnlyKeys by app.clusters.readOnly.collectAsStateWithLifecycle()
  var found by remember(preview) { mutableStateOf(FoundCluster.of(preview, clusters)) }
  var editing by remember { mutableStateOf<FoundCluster?>(null) }
  var readOnly by remember { mutableStateOf(true) }
  var busy by remember { mutableStateOf(false) }
  var failure by remember { mutableStateOf<Txt?>(null) }
  // The keys of the clusters the file reached, once it is added.
  var added by remember { mutableStateOf<List<String>?>(null) }
  val keys = added
  if (keys != null) {
    Imported(clusters.filter { it.key in keys }, onClose)
    return
  }
  val plan = remember(clusters, preview, found) { preview.plan(clusters, found.map { it.line.name }.toSet()) }
  val changes = remember(clusters, preview) { preview.changes(clusters) }
  val ticked = found.filter { it.ticked }

  fun add() {
    busy = true
    scope.launch {
      try {
        val before = clusters.map { it.key }.toSet()
        val stored = app.importKubeconfig(Kubeconfig.keeping(preview.text, ticked.map { it.line.name }.toSet()), readOnly)
        for (cluster in stored) {
          val chosen = ticked.firstOrNull { it.line.name == cluster.context } ?: continue
          readNamespaces(app, cluster, chosen)
          if (cluster.key in before) continue
          app.clusters.setName(cluster.key, chosen.name)
          app.clusters.setColor(cluster.key, chosen.color)
          chosen.given?.let { app.setServer(cluster, it) }
        }
        added = stored.map { it.key }
      } catch (e: Exception) {
        failure = e.txt()
      }
      busy = false
    }
  }

  SheetTitle(stringResource(R.string.import_title_kube))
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
  // The rows and the switch scroll so the buttons stay in view.
  Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val shared = sharedOf(found)
    FlatRows(found) { cluster ->
      val name = cluster.line.name
      val stored = clusters.firstOrNull { it.context == name && plan.takes(it) }
      val namesakes = plan.namesakes[name]?.let { same -> txt(if (same.any { it.key in readOnlyKeys }) R.string.import_namesake_read_only else R.string.import_namesake, same.mapNotNull { it.server ?: it.address }.distinct().joinToString(", ").ifEmpty { "?" }) }
      FoundRow(
        cluster,
        stored,
        ticks = found.size > 1,
        told = listOfNotNull(cluster.line.route),
        cautions = listOfNotNull(changes[name]?.let { txt(R.string.way_changes, it.joined(", ")) }, namesakes),
        shared = shared,
      ) {
        editing = cluster
      }
    }
    SharedCautions(shared)
    // The way past an exec plugin Lookout does not know, under the rows it keeps out.
    if (found.any { it.execProgram != null }) PhoneIdentityLink()
    if (found.any { it.opens && it.line.name in plan.added }) StartReadOnly(readOnly) { readOnly = it }
  }
  failure?.let { Failure(it) }
  MainButton(stringResource(R.string.import_add), enabled = ticked.isNotEmpty() && !busy, onClick = ::add)
  TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
  editing?.let { cluster -> EditDialog(cluster, onSplit = { found = FoundCluster.split(found, cluster) }) { editing = null } }
}

/** How many clusters were added or took new credentials; one alone says whether it answers, and can be put in use. */
@Composable
private fun Imported(clusters: List<StoredCluster>, onClose: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val selected by app.clusters.selected.collectAsStateWithLifecycle()
  val switch = LocalClusterSwitch.current
  SheetTitle(pluralStringResource(R.plurals.fleet_imported, clusters.size, clusters.size))
  val one = clusters.singleOrNull()
  if (one != null) TriedRow(one, isSelected = one == selected, tried = rememberTried(one), radio = false) {}
  if (one != null && one != selected) {
    MainButton(stringResource(R.string.cluster_use)) {
      switch(one)
      onClose()
    }
    TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.oidc_close)) }
  } else {
    MainButton(stringResource(R.string.oidc_close), onClick = onClose)
  }
}
