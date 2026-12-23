package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.store.Uses
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.FilterField
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.OutlinedButton
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.machines.rememberClusterData
import casa.nerds.lookout.ui.theme.Mono

/** The kinds a new object may be of, in the order they are offered. */
internal object CreateKinds {

  /**
   * The kinds of [catalog] the server creates and [query] names (a part of the kind, a short
   * name, a group): those [near] what the person was looking at, those they open most ([uses]),
   * the usual ones, then the others by name.
   */
  fun offered(catalog: ApiCatalog, near: List<String>, uses: Uses, query: String): List<ApiKind> {
    val first = near.mapNotNull { catalog.resolve(it) }
    val typed = query.trim().lowercase()
    fun rank(k: ApiKind): Int = first.indexOf(k).takeIf { it >= 0 } ?: first.size
    fun usual(k: ApiKind): Int = USUAL.indexOf(k.kind).takeIf { it >= 0 && k.builtIn } ?: USUAL.size
    return catalog.kinds
      .filter { k -> k.creates && (typed.isEmpty() || typed in k.kind.lowercase() || typed in k.fullName || k.shortNames.any { it.startsWith(typed) }) }
      .sortedWith(
        compareBy<ApiKind> { typed.isNotEmpty() && !it.kind.lowercase().startsWith(typed) && typed !in it.shortNames }
          .thenBy(::rank)
          .thenByDescending { uses.ofKind(it.kind) }
          .thenBy(::usual)
          .thenBy { it.kind.lowercase() }
          .thenBy { it.type.group }
      )
  }

  private val USUAL =
    listOf(
      "Deployment", "Service", "ConfigMap", "Secret", "Namespace", "PersistentVolumeClaim", "CronJob", "Job", "StatefulSet", "DaemonSet", "Pod", "Ingress", "HTTPRoute",
      "NetworkPolicy", "HorizontalPodAutoscaler", "PodDisruptionBudget", "ServiceAccount", "Role", "RoleBinding", "ClusterRole", "ClusterRoleBinding",
    )
}

/** Asks for the kind of a new object, or for a text of several ([onYaml]). The list is narrowed to [typed] at first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreateKindSheet(near: List<String>, typed: String, onPick: (ResourceType) -> Unit, onYaml: () -> Unit, onDismiss: () -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val data = rememberClusterData() ?: return
  val read by data.catalog.state.collectAsStateWithLifecycle()
  // Without the discovery of the cluster, the kinds Lookout knows can still be created.
  val catalog = remember(read.value, read.error != null) { read.value ?: if (read.error != null) KNOWN else null }
  // As they were when the sheet opened: the rows do not move.
  val uses = remember { app.recents.uses.value }
  var query by rememberSaveable { mutableStateOf(typed) }
  val kinds = remember(catalog, near, query) { catalog?.let { CreateKinds.offered(it, near, uses, query) } }
  Sheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
    Column(Modifier.fillMaxWidth()) {
      SheetTitle(stringResource(R.string.create_kind_title), Modifier.padding(horizontal = 16.dp))
      FilterField(query, stringResource(R.string.create_kind_search)) { query = it }
      when {
        kinds == null -> EmptyNote(stringResource(R.string.create_reading), Modifier.padding(horizontal = 16.dp))
        kinds.isEmpty() -> EmptyNote(stringResource(R.string.create_kind_none), Modifier.padding(horizontal = 16.dp))
      }
      // As high with few kinds left as with all of them: the field stays in place while it is typed in.
      LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(start = 16.dp, top = 8.dp, end = 16.dp)) {
        items(kinds.orEmpty(), key = { it.fullName }) { k ->
          ListRow(onClick = { onPick(k.type) }, modifier = Modifier.bleed(), edge = BLEED) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
              Text(k.kind, fontFamily = Mono, style = MaterialTheme.typography.titleSmall)
              Text(k.type.group, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }
      }
      OutlinedButton(onClick = onYaml, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.create_yaml)) }
    }
  }
}

private val KNOWN by lazy { ApiCatalog(ResourceTypes.searchable.map { ApiKind(it, it.kind.lowercase(), emptyList()) }) }
