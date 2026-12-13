package casa.nerds.lookout.ui.settings

import casa.nerds.lookout.ui.components.collectOnPage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.NodePools
import casa.nerds.lookout.kube.PoolSubject
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.theme.Mono

/**
 * The node label that names the pools of [cluster], which the Machines tab groups by, and the
 * way to name another: once a worker carries the label chosen here, it alone names the pools.
 * Saving another label hands the grouping back to the tab ([MachinesView.withPoolLabel]).
 */
@Composable
internal fun PoolLabelRow(app: LookoutApplication, cluster: StoredCluster) {
  val views by app.machinesViews.views.collectAsStateWithLifecycle()
  val chosen = views[cluster.key]?.poolLabel
  var editing by rememberSaveable { mutableStateOf(false) }
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.cluster_pool_label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (chosen != null) Selectable(Modifier.weight(1f)) { Text(chosen, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    else Text(stringResource(R.string.cluster_pool_label_auto), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    TextButton(onClick = { editing = true }) { Text(stringResource(R.string.cluster_pool_label_change)) }
  }
  if (editing) PoolLabelSheet(app, cluster, chosen, onSave = { key -> app.machinesViews.change(cluster.key) { it.withPoolLabel(key) } }) { editing = false }
}

/**
 * Asks for the label: typed, or picked among the keys the nodes of the cluster carry that could
 * group them. Nothing typed leaves the pools to Lookout; what is not a label key cannot be saved.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PoolLabelSheet(app: LookoutApplication, cluster: StoredCluster, current: String?, onSave: (String?) -> Unit, onDone: () -> Unit) {
  var typed by rememberSaveable { mutableStateOf(current.orEmpty()) }
  val nodes by app.data(cluster).nodes.collectOnPage()
  val carried = remember(nodes.value) { NodePools.candidates(nodes.value.orEmpty().map { PoolSubject(it.metadata.name, it.metadata.labels, controlPlane = it.isControlPlane) }) }
  val blank = typed.isBlank()
  val key = NodePools.labelKey(typed)
  fun save() {
    if (!blank && key == null) return
    onSave(key)
    onDone()
  }
  Sheet(onDismissRequest = onDone, sheetState = rememberSheetState()) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Text(stringResource(R.string.cluster_pool_label), style = MaterialTheme.typography.headlineSmall)
      Text(stringResource(R.string.cluster_pool_label_hint, NodePools.LABELS.take(3).joinToString(", ") { it.key }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      InsetField(
        value = typed,
        onValueChange = { typed = it },
        placeholder = NodePools.LABELS.first().key,
        label = stringResource(R.string.cluster_pool_label),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { save() }),
      )
      if (!blank && key == null) Text(stringResource(R.string.cluster_pool_label_invalid), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
      if (carried.isNotEmpty()) {
        Text(stringResource(R.string.cluster_pool_label_carried), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          carried.forEach { k -> FilterChip(selected = k == key, onClick = { typed = k }, label = { Text(k, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
        }
      }
      Button(enabled = blank || key != null, onClick = ::save, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(if (key != null) stringResource(R.string.cluster_pool_label_save, key) else stringResource(R.string.cluster_pool_label_clear))
      }
    }
  }
}
