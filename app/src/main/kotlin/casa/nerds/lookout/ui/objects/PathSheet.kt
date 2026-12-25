package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Outside
import casa.nerds.lookout.kube.PathApp
import casa.nerds.lookout.kube.PathReport
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.FilterField
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.OutlinedButton
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.machines.rememberClusterData
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Whether the app of [pod] can reach another, and the other way round, as the network policies
 * have it: the other app is picked among those of the cluster, then each port says what lets it
 * through or stops it. An address outside the cluster is typed. Nothing is sent to either.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PathSheet(pod: KubePod, navigate: (NavKey) -> Unit, onDismiss: () -> Unit) {
  val data = rememberClusterData() ?: return
  val from = remember(pod) { PathApp(pod.workload, pod.metadata.name) }
  var query by rememberSaveable { mutableStateOf("") }
  var picked by remember { mutableStateOf<PathApp?>(null) }
  var outside by remember { mutableStateOf<Outside?>(null) }
  Sheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
    Column(Modifier.fillMaxWidth()) {
      val to = picked
      val address = outside
      if (to != null) {
        PathAnswer(from, to.workload.name, navigate, read = { data.policyPath(from, to) }) { picked = null }
      } else if (address != null) {
        PathAnswer(from, address.host, navigate, read = { data.policyPath(from, address) }) { outside = null }
      } else {
        SheetTitle(stringResource(R.string.netpath_title, from.workload.name), Modifier.padding(horizontal = 16.dp))
        FilterField(query, stringResource(R.string.netpath_search)) { query = it }
        val read by data.pods.state.collectAsStateWithLifecycle()
        val apps by produceState<List<PathApp>?>(null, read.value) { value = read.value?.let { withContext(Dispatchers.Default) { PathApp.of(it, from.workload.namespace, from.workload) } } }
        // `db.shop` is a Service of the cluster when shop is one of its namespaces.
        val typed = remember(query, read.value) { Outside.of(query)?.takeIf { o -> read.value.orEmpty().none { it.namespace == o.host.substringAfter('.') } } }
        val holder = remember(read.value, typed) { typed?.takeIf { it.isIp }?.let { PathApp.at(read.value.orEmpty(), it.host) } }
        val shown = remember(apps, query, holder) { if (holder != null) listOf(holder) else apps?.let { PathApp.matching(it, query) } }
        val failure = read.error
        when {
          shown == null && failure != null -> NoticeView(failure.toNotice(), Modifier.padding(16.dp), fixes = clusterFixes(navigate) { data.pods.refresh(Priority.USER) })
          shown == null -> Reading(stringResource(R.string.netpath_reading_apps), Modifier.padding(16.dp))
          shown.isEmpty() && typed == null -> EmptyNote(stringResource(R.string.netpath_no_app), Modifier.padding(horizontal = 16.dp))
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(start = 16.dp, top = 8.dp, end = 16.dp)) {
          if (typed != null && holder == null)
            item(key = "outside") {
              ListRow(onClick = { outside = typed }, modifier = Modifier.bleed(), edge = BLEED) {
                Text(typed.host, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.netpath_outside, typed.port.toString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
          items(shown.orEmpty(), key = { it.workload.run { "$kind/$namespace/$name" } }) { app ->
            ListRow(onClick = { picked = app }, modifier = Modifier.bleed(), edge = BLEED) {
              Text(app.workload.name, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
              Text(listOf(app.workload.kind, app.workload.namespace).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
    }
  }
}

/** What the policies make of the traffic between [from] and [to], as [read] has it, or why they could not be read. */
@Composable
private fun ColumnScope.PathAnswer(from: PathApp, to: String, navigate: (NavKey) -> Unit, read: suspend () -> PathReport, onOther: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  var tries by remember { mutableIntStateOf(0) }
  var report by remember { mutableStateOf<PathReport?>(null) }
  var failed by remember { mutableStateOf<ReadFailure?>(null) }
  LaunchedEffect(from, to, tries) {
    failed = null
    try {
      report = read()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      failed = app.failure(e)
    }
  }
  SheetTitle(stringResource(R.string.netpath_between, from.workload.name, to), Modifier.padding(horizontal = 16.dp))
  LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp)) {
    val told = report
    val failure = failed
    if (failure != null) {
      item(key = "failed") { NoticeView(failure.toNotice(), Modifier.padding(vertical = 8.dp), fixes = clusterFixes(navigate) { tries++ }) }
    } else if (told == null) {
      item(key = "reading") { Reading(stringResource(R.string.netpath_reading), Modifier.padding(vertical = 16.dp)) }
    } else {
      fun way(key: String, name: String, entries: List<Entry>) {
        if (entries.isEmpty()) return
        item(key = key) { SectionTitle(stringResource(R.string.netpath_to, name)) }
        items(entries, key = { "$key-${it.title}" }) { EntryRow(it, glyphs = true, navigate, browse = {}) }
      }
      way("there", to, told.there)
      way("back", from.workload.name, told.back)
      items(told.portless, key = { "portless-$it" }) { EmptyNote(stringResource(R.string.netpath_portless, it), Modifier.padding(top = 8.dp)) }
      if (told.admin) item(key = "admin") { EmptyNote(stringResource(R.string.netpath_admin), Modifier.padding(top = 8.dp)) }
      item(key = "how") { Text(stringResource(R.string.netpath_how), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp)) }
    }
  }
  OutlinedButton(onClick = onOther, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { Text(stringResource(R.string.netpath_other)) }
}
