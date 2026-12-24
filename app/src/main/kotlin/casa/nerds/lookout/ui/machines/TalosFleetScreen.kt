package casa.nerds.lookout.ui.machines

import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.talosFixes
import casa.nerds.lookout.data.Cause
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.PullToRead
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.Ref
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.talos.TalosGate
import casa.nerds.lookout.ui.components.SensitiveCopies
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.FleetMachine
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.TalosFleetKey
import casa.nerds.lookout.navigation.TalosResourceKey
import casa.nerds.lookout.talos.TalosFleet
import casa.nerds.lookout.talos.TalosPage
import casa.nerds.lookout.talos.TalosRow
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.ScrollEdge
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How many machines one fleet view reads: each costs a call. */
internal const val MAX_MACHINES = 12

/** The type picker of the fleet view: a type opens its resources on every machine. */
@Composable
fun TalosFleetTypesScreen(onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  TalosTypePicker(stringResource(R.string.talos_fleet_scope), onBack, navigate) { navigate(TalosFleetKey(it.type)) }
}

/**
 * One resource type on every Talos machine: a header per machine, then that machine's rows as
 * its own page shows them, each opening the page of its resource. Each machine is one read with its own state, so one that does not
 * answer takes a line under its header and holds nothing back; machines that answered come
 * first. Reads are seldom repeated on their own; a pull reads them all again.
 *
 * In thumb reach, a chip narrows the view to one machine and the field to the rows holding a
 * value; under a filter, a machine that answered with no such row is left out.
 *
 * A type that holds secrets is read once on each machine, behind one device unlock asked when
 * the screen opens; what came back is held by this screen only, behind [SecureWindow], and a
 * pull asks the unlock again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TalosFleetScreen(key: TalosFleetKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val data = rememberClusterData()
  val catalog = loaded(data?.talosCatalog)
  val nodes = loaded(data?.nodes)
  val retryCatalog = rememberPull(data?.talosCatalog)
  val nodeFixes = clusterFixes(navigate, rememberPull(data?.nodes))
  val type = catalog.value?.find(key.type)
  val locked = type?.let(TalosGate::locked)
  val machines = remember(nodes.value) { nodes.value?.let { Fleet.talosMachines(it) } }
  var filter by rememberSaveable { mutableStateOf(key.filter) }
  var picked by rememberSaveable { mutableStateOf<String?>(null) }
  val one = machines?.firstOrNull { it.name == picked }
  // A picked machine is read alone, whether or not it is among the first ones.
  val read = one?.let(::listOf) ?: machines.orEmpty().take(MAX_MACHINES)
  val reads = remember(data, type, locked, read.map { it.address }) { if (data == null || type == null || locked != null) emptyList() else read.map { it to data.talosFleetResources(it.address.orEmpty(), type) } }
  val revealed =
    // Asked once the machines are known: an unlock with nothing to read would be wasted.
    if (data != null && type != null && locked != null && !machines.isNullOrEmpty()) {
      rememberLockedRead(listOf(key, read.map { it.address }), type, stringResource(R.string.talos_fleet_scope), data.demo, data::failure) { unlock -> data.talosRevealEach(read.map { it.address.orEmpty() }, type, unlock) }
    } else null
  val states =
    if (revealed != null) {
      val answers = revealed.value
      if (answers == null) emptyList() else read.map { m -> m to answers[m.address.orEmpty()].let { Loaded(value = it?.getOrNull(), error = it?.exceptionOrNull()?.let { e -> data?.failure(e) ?: ReadFailure.of(e) }) } }
    } else reads.map { (m, resource) -> key(m.name) { m to resource.collectOnPage().value } }

  // Each row and what the filter reads of it, built off the main thread when a machine answers.
  val answers = states.map { (m, state) -> m.name to state.value }
  val texts by
    produceState(emptyMap<String, List<Pair<TalosRow, String>>>(), type, answers) {
      value = withContext(Dispatchers.Default) { answers.mapNotNull { (name, list) -> if (type == null || list == null) null else name to list.map { TalosPage.row(type, it) to TalosFleet.searchText(type, it) } }.toMap() }
    }
  val rows = remember(texts, filter) { texts.mapValues { (_, list) -> list.filter { TalosFleet.matches(it.second, filter) }.map { it.first } } }
  val matching = states.count { (m, _) -> !rows[m.name].isNullOrEmpty() }
  val shown = states.filter { (m, _) -> filter.isBlank() || rows[m.name]?.isEmpty() != true }.sortedByDescending { (m, state) -> rows[m.name] != null && state.error == null }

  // Machines change places as they answer. A list still at its top stays there, where it would
  // otherwise follow the header it showed first.
  val listState = rememberLazyListState()
  val order = shown.map { (m, _) -> m.name }
  val placed = remember { Ref<List<String>>() }
  SideEffect {
    if (placed.value != order) {
      placed.value = order
      if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) listState.requestScrollToItem(0)
    }
  }

  val pull: () -> Unit = {
    revealed?.open()
    (reads.map { it.second } + listOfNotNull(data?.nodes, data?.talosCatalog.takeIf { type == null })).forEach { it.refresh(Priority.USER) }
  }

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    val group = key.type.substringAfter('.')
    // The count sits under the name: most type names leave it no room beside them.
    ScreenHeader(key.type.substringBefore('.'), machines?.let { pluralStringResource(R.plurals.talos_fleet_machines, it.size, it.size, group) } ?: group, onBack) { CopyButton(stringResource(R.string.copy_type)) { key.type } }
    ScrollEdge(listState)
    PullToRead(pull, Modifier.weight(1f), refreshing = revealed?.opening == true) {
      SensitiveCopies {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          when {
            data == null -> item { EmptyNote(stringResource(R.string.load_no_cluster)) }
            // The catalog is still being read, could not be, or does not hold this type.
            type == null ->
              item {
                if (catalog.value != null) Text(stringResource(R.string.talos_type_refused), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                else StateLine(catalog, stringResource(R.string.machine_reading_types), fixes = talosFixes(retryCatalog))
              }
            machines == null -> item { StateLine(nodes, stringResource(R.string.fleet_loading), fixes = nodeFixes) }
            machines.isEmpty() -> item { EmptyNote(stringResource(R.string.talos_fleet_no_machines)) }
          }
          if (revealed != null && locked != null && revealed.value == null) item { LockedType(locked, data?.demo == true, revealed, Modifier.padding(top = 8.dp), showable = true) }
          else if (locked != null) item { CredentialsMark(locked, Modifier.padding(top = 8.dp)) }
          if (type != null) {
            shown.forEach { (m, state) ->
              val found = rows[m.name]
              item(key = "machine|${m.name}") { MachineHeader(m) { navigate(MachineKey(m.address, m.name)) } }
              if (state.error != null || found == null) item(key = "state|${m.name}") { StateLine(state, stringResource(R.string.talos_fleet_reading), detail = false) }
              // One line under its machine, as the line that reads it or tells its failure: a card per machine would stack.
              else if (found.isEmpty()) item(key = "state|${m.name}") { NoticeView(Notice(Cause.INFO, txt(R.string.talos_resources_none), scope = Scope.ROW)) }
              items(found.orEmpty(), key = { "row|${m.name}|${it.resource.id}" }) { row -> ResourceRow(type, row) { navigate(TalosResourceKey(m.address, m.name, type.type, row.resource.id)) } }
            }
            if (one == null && machines != null && machines.size > read.size) {
              item(key = "capped") { Note(stringResource(R.string.talos_fleet_capped, read.size, machines.size), Modifier.padding(top = 8.dp)) }
            }
          }
        }
      }
    }
    if (type != null && !machines.isNullOrEmpty()) {
      if (filter.isNotBlank()) Note(pluralStringResource(R.plurals.talos_fleet_matching, states.size, matching, states.size), Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
      if (machines.size > 1) {
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          item(key = "all") { FilterChip(selected = one == null, onClick = { picked = null }, label = { Text(stringResource(R.string.talos_fleet_all)) }) }
          items(machines, key = { "chip|${it.name}" }) { m -> FilterChip(selected = one?.name == m.name, onClick = { picked = m.name }, label = { Text(m.name, fontFamily = Mono) }) }
        }
      }
      FilterField(filter, { filter = it }, stringResource(R.string.talos_fleet_filter))
    }
  }
}

/** A machine's name and address, both copyable; a tap opens the machine. */
@Composable
private fun MachineHeader(m: FleetMachine, onOpen: () -> Unit) {
  Row(Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(m.name, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    Text(m.address.orEmpty(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    CopyMenu(m.name, listOf(stringResource(R.string.copy_name) to { m.name }, stringResource(R.string.copy_address) to { m.address.orEmpty() }))
  }
}
