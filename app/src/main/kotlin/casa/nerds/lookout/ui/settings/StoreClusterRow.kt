package casa.nerds.lookout.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.SharedStore
import casa.nerds.lookout.integrations.StoreCluster
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.theme.Mono

/** Which cluster of a metrics store that holds several is read, and the way to pick another: one more line of the store's row, none for a store of one cluster. */
@Composable
internal fun StoreClusterRow(app: LookoutApplication, store: Integration) {
  val held = app.integrations.storeClusters.collectAsStateWithLifecycle().value?.takeIf { it.store == store.id }?.clusters.orEmpty()
  if (held.size < 2) return
  var picking by rememberSaveable { mutableStateOf(false) }
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.store_cluster), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val within = store.within
    if (within == null) Text(stringResource(R.string.store_cluster_every, held.size), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    else Selectable(Modifier.weight(1f)) { Text(within.matcher, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    TextButton(onClick = { picking = true }) { Text(stringResource(R.string.mimir_tenant_change)) }
  }
  if (picking) StoreClusterSheet(held, store.within, onPick = app.integrations::chooseStoreCluster) { picking = false }
}

/** The clusters of the store to pick one of, those with a node of this cluster said to be, or all of them added up. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoreClusterSheet(held: List<StoreCluster>, picked: StoreCluster?, onPick: (String) -> Unit, onDone: () -> Unit) {
  val pick = { choice: String ->
    onPick(choice)
    onDone()
  }
  Sheet(onDismissRequest = onDone, sheetState = rememberSheetState()) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      SheetTitle(stringResource(R.string.store_cluster_title))
      Text(stringResource(R.string.store_cluster_hint, held.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
        held.forEach { cluster ->
          ChoiceRow(selected = cluster == picked, enabled = true, onClick = { pick(cluster.matcher) }) {
            if (cluster.value.isEmpty()) Text(stringResource(R.string.store_cluster_unlabelled, cluster.label), style = MaterialTheme.typography.bodyMedium)
            else Text(cluster.value, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
            if (cluster.own) Text(stringResource(R.string.store_cluster_own), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
        }
        ChoiceRow(selected = picked == null, enabled = true, onClick = { pick(SharedStore.EVERY) }) { Text(stringResource(R.string.store_cluster_every, held.size), style = MaterialTheme.typography.bodyMedium) }
      }
    }
  }
}
