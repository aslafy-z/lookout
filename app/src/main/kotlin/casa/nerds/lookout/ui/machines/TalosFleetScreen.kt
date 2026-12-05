package casa.nerds.lookout.ui.machines

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.Ref
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.FleetMachine
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.TalosFleetKey
import casa.nerds.lookout.navigation.TalosResourcesKey
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch

/** How many machines one fleet view reads: each costs a call. */
private const val MAX_MACHINES = 12

/** The type picker of the fleet view: a type opens its resources on every machine. */
@Composable
fun TalosFleetTypesScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  TalosTypePicker(stringResource(R.string.talos_fleet_scope), onBack) { navigate(TalosFleetKey(it.type)) }
}

/**
 * One resource type on every Talos machine: a header per machine, then that machine's rows as
 * its own page shows them. Each machine is one read with its own state, so one that does not
 * answer takes a line under its header and holds nothing back; machines that answered come
 * first. Reads are seldom repeated on their own; a pull reads them all again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TalosFleetScreen(key: TalosFleetKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val data = rememberClusterData()
  val catalog = loaded(data?.talosCatalog)
  val nodes = loaded(data?.nodes)
  val type = catalog.value?.find(key.type)
  val machines = remember(nodes.value) { nodes.value?.let { Fleet.talosMachines(it) } }
  val read = machines.orEmpty().take(MAX_MACHINES)
  val rest = machines.orEmpty().drop(MAX_MACHINES)
  val reads = remember(data, type, read.map { it.address }) { if (data == null || type == null) emptyList() else read.map { it to data.talosFleetResources(it.address.orEmpty(), type) } }
  val states = reads.map { (m, resource) -> key(m.name) { m to resource.state.collectAsStateWithLifecycle().value } }
  val ordered = states.sortedByDescending { (_, state) -> state.value != null && state.error == null }

  // Machines change places as they answer. A list still at its top stays there, where it would
  // otherwise follow the header it showed first.
  val listState = rememberLazyListState()
  val order = ordered.map { (m, _) -> m.name }
  val placed = remember { Ref<List<String>>() }
  SideEffect {
    if (placed.value != order) {
      placed.value = order
      if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) listState.requestScrollToItem(0)
    }
  }

  var pulling by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val pull: () -> Unit = {
    pulling = true
    scope.launch {
      try {
        (reads.map { it.second } + listOfNotNull(data?.nodes, data?.talosCatalog.takeIf { type == null })).map { it.refresh(Priority.USER) }.awaitAll()
      } finally {
        pulling = false
      }
    }
  }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val group = key.type.substringAfter('.')
    // The count sits under the name: most type names leave it no room beside them.
    ScreenHeader(key.type.substringBefore('.'), machines?.let { pluralStringResource(R.plurals.talos_fleet_machines, it.size, it.size, group) } ?: group, onBack) { CopyButton(key.type) { key.type } }
    PullToRefreshBox(isRefreshing = pulling, onRefresh = pull, modifier = Modifier.fillMaxSize()) {
      LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
          data == null -> item { Note(stringResource(R.string.load_no_cluster)) }
          // The catalog is still being read, could not be, or does not hold this type.
          type == null ->
            item {
              if (catalog.value != null) Text(stringResource(R.string.talos_type_refused), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
              else StateLine(catalog, stringResource(R.string.machine_reading_types))
            }
          machines == null -> item { StateLine(nodes, stringResource(R.string.fleet_loading)) }
          machines.isEmpty() -> item { Note(stringResource(R.string.talos_fleet_no_machines)) }
        }
        if (type != null) {
          ordered.forEach { (m, state) ->
            val list = state.value
            item(key = "machine|${m.name}") { MachineHeader(m) { navigate(MachineKey(m.address, m.name)) } }
            if (state.error != null || list == null) item(key = "state|${m.name}") { StateLine(state, stringResource(R.string.talos_fleet_reading)) }
            else if (list.isEmpty()) item(key = "state|${m.name}") { Note(stringResource(R.string.talos_resources_none)) }
            items(list.orEmpty(), key = { "row|${m.name}|${it.id}" }) { r -> ResourceRow(type, r) }
          }
          if (rest.isNotEmpty()) {
            item(key = "capped") { Note(stringResource(R.string.talos_fleet_capped, read.size, read.size + rest.size), Modifier.padding(top = 8.dp)) }
            items(rest, key = { "rest|${it.name}" }) { m -> MachineHeader(m) { navigate(TalosResourcesKey(m.address, m.name, key.type)) } }
          }
        }
      }
    }
  }
}

/** A machine's name and address, both copyable; a tap goes where [onOpen] says. */
@Composable
private fun MachineHeader(m: FleetMachine, onOpen: () -> Unit) {
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(m.name, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    Text(m.address.orEmpty(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    CopyMenu(m.name, listOf(stringResource(R.string.copy_name) to { m.name }, stringResource(R.string.copy_address) to { m.address.orEmpty() }))
  }
}
