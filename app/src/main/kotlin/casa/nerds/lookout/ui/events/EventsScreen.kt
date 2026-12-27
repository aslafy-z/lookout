package casa.nerds.lookout.ui.events

import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.GlyphRoom
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.ListRow
import androidx.compose.foundation.BorderStroke
import casa.nerds.lookout.navigation.OfferRest
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.components.LocalPageReads
import casa.nerds.lookout.ui.components.PullToRead
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.rowLine
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.node.Ref
import casa.nerds.lookout.ui.components.holdPlace
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.nestedscroll.nestedScroll
import casa.nerds.lookout.ui.components.KeepSideways
import casa.nerds.lookout.ui.search.SearchAction
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.EventChip
import casa.nerds.lookout.kube.EventChips
import casa.nerds.lookout.kube.EventIndex
import casa.nerds.lookout.kube.EventLine
import casa.nerds.lookout.kube.EventQuery
import casa.nerds.lookout.kube.EventRow
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.data.TalosEventsState
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.talos.TalosEvents
import casa.nerds.lookout.ui.components.FilterField
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.shownBeside
import casa.nerds.lookout.ui.components.tapWhen
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import casa.nerds.lookout.ui.components.ago
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.components.line
import casa.nerds.lookout.ui.components.rememberNow
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import kotlinx.coroutines.flow.drop
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.ui.components.StaleStrip
import casa.nerds.lookout.data.talosEventsNotice
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Notice
import casa.nerds.lookout.data.Cause

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventsScreen(onOpenSettings: () -> Unit, navigate: (NavKey) -> Unit) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val page = LocalPageReads.current
  var kept by rememberSaveable(stateSaver = EventFilters.Saver) { mutableStateOf(EventFilters()) }
  val viewModel: EventsViewModel = viewModel { EventsViewModel(app, page, kept) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val filters by viewModel.filters.collectAsStateWithLifecycle()
  LaunchedEffect(filters) { kept = filters }
  // Typed here and handed to the model, so the field never waits for the list.
  var text by rememberSaveable { mutableStateOf(filters.query.text) }
  var facet by rememberSaveable { mutableStateOf<EventFacet?>(null) }
  // The row last pressed, by key: beside its page it stays the marked one. Another cluster starts afresh.
  val cluster = app.clusters.selected.collectAsStateWithLifecycle().value?.key
  var tapped by rememberSaveable(cluster) { mutableStateOf<String?>(null) }
  // The cluster the filters were chosen on, kept as they are: a switch made while the tab is away counts too.
  var chosenOn by rememberSaveable { mutableStateOf(cluster) }
  LaunchedEffect(cluster) {
    if (cluster == null || cluster == chosenOn) return@LaunchedEffect
    if (chosenOn != null) viewModel.leaveCluster()
    chosenOn = cluster
  }
  val clear = {
    text = ""
    viewModel.clearQuery()
  }

  val compact = LocalPane.current.compact
  val live = state as? EventsUiState.Live
  // Beside the list, before the person opens anything: what the newest warning is about, else the newest event.
  val of = live?.key ?: (state as? EventsUiState.Failed)?.key
  OfferRest(of, settled = live != null || state is EventsUiState.Failed, live?.rows) { live?.rows.orEmpty().let { rows -> rows.filter { it.isWarning }.mapNotNull(::target) + rows.filterNot { it.isWarning }.mapNotNull(::target) } }
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    Row {
      Column(Modifier.weight(1f).padding(start = if (compact) 12.dp else 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
        Text(stringResource(R.string.tab_events), style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineMedium)
        if (!compact) Text(subtitle(state), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      if (!compact && !LocalPane.current.clusterInRail) SearchAction(Modifier.padding(top = 12.dp, end = 8.dp))
    }
    // A compact list is its rows: the filters belong to the full width.
    if (state != EventsUiState.NoCluster && !compact) {
      FilterField(text, stringResource(R.string.events_filter_placeholder)) {
        text = it
        viewModel.setText(it)
      }
    }
    if (!compact) LazyRow(Modifier.nestedScroll(KeepSideways), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      item(key = "warnings") { Toggle(filters.warningsOnly, viewModel::toggleWarnings, R.string.events_warnings) }
      item(key = "fold") { Toggle(filters.foldRepeats, viewModel::toggleFold, R.string.events_fold) }
      if (live?.talosPaired == true) item(key = "talos") { Toggle(filters.talos, viewModel::toggleTalos, R.string.events_talos) }
      if (live != null) {
        items(EventFacet.entries, key = { it.name }) { f -> FacetChip(f, selectedOf(filters.query, f), open = facet == f) { facet = if (facet == f) null else f } }
      }
    }
    val opened = facet
    if (live != null && opened != null && !compact) {
      FacetPanel(chipsOf(live.chips, opened), selectedOf(filters.query, opened)) { viewModel.toggle(opened, it) }
    }
    when (val s = state) {
      EventsUiState.NoCluster -> Empty(stringResource(R.string.events_no_cluster), stringResource(R.string.events_open_fleet), onOpenSettings)
      is EventsUiState.Loading -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { CircularProgressIndicator() }
      is EventsUiState.Failed -> Column(Modifier.padding(16.dp)) { NoticeView(s.problem.toNotice(), fixes = clusterFixes(navigate, viewModel::refresh)) }
      is EventsUiState.Live -> {
        // The events known stay, dated, while the watch cannot follow the cluster.
        StaleStrip(s.problem?.toNotice()?.stale(Instant.ofEpochMilli(s.problemSince ?: System.currentTimeMillis())), clusterFixes(navigate, viewModel::refresh))
        PullToRead(viewModel::refresh, Modifier.fillMaxSize()) {
          when {
            // A Talos machine that does not answer has its line even when no row shows.
            s.rows.isNotEmpty() || s.talos?.problems?.isNotEmpty() == true -> EventList(s, tapped, onClear = clear, fixes = clusterFixes(navigate, viewModel::refresh), navigate = navigate) { tapped = it }
            s.hidden > 0 -> Empty(pluralStringResource(R.plurals.events_hidden_match, s.hidden, s.hidden), stringResource(R.string.events_show_all), viewModel::toggleWarnings)
            !filters.query.isEmpty -> Empty(stringResource(R.string.events_none_match), stringResource(R.string.clear_filters), clear)
            // Warnings only hide the events the cluster holds: the note shows them all.
            filters.warningsOnly && s.total > 0 -> Empty(stringResource(R.string.events_none_warning), stringResource(R.string.events_show_all), viewModel::toggleWarnings)
            else -> Empty(stringResource(if (filters.warningsOnly) R.string.events_none_warning else R.string.events_none))
          }
        }
      }
    }
  }
}

private fun selectedOf(query: EventQuery, facet: EventFacet): Set<String> =
  when (facet) {
    EventFacet.NAMESPACE -> query.namespaces
    EventFacet.KIND -> query.kinds
    EventFacet.REASON -> query.reasons
  }

private fun chipsOf(chips: EventChips, facet: EventFacet): List<EventChip> =
  when (facet) {
    EventFacet.NAMESPACE -> chips.namespaces
    EventFacet.KIND -> chips.kinds
    EventFacet.REASON -> chips.reasons
  }

@Composable
private fun Toggle(selected: Boolean, onClick: () -> Unit, label: Int) {
  FilterChip(
    selected = selected,
    onClick = onClick,
    label = { Text(stringResource(label)) },
    leadingIcon = if (selected) ({ Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(20.dp)) }) else null,
  )
}

/** One kind of chips, folded into a chip that says what is chosen and opens the values under the row. */
@Composable
private fun FacetChip(facet: EventFacet, selected: Set<String>, open: Boolean, onClick: () -> Unit) {
  val name =
    stringResource(
      when (facet) {
        EventFacet.NAMESPACE -> R.string.events_facet_namespace
        EventFacet.KIND -> R.string.events_facet_kind
        EventFacet.REASON -> R.string.events_facet_reason
      }
    )
  FilterChip(
    selected = selected.isNotEmpty(),
    onClick = onClick,
    label = {
      Text(
        when (selected.size) {
          0 -> name
          1 -> stringResource(R.string.events_facet_one, name, selected.first())
          else -> stringResource(R.string.events_facet_several, name, selected.size)
        },
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.widthIn(max = 220.dp),
      )
    },
    trailingIcon = {
      Icon(
        painterResource(R.drawable.ic_chevron),
        contentDescription = stringResource(if (open) R.string.events_facet_close else R.string.events_facet_open),
        modifier = Modifier.size(20.dp).rotate(if (open) -90f else 90f),
      )
    },
  )
}

/** The values of one kind of chips, the most frequent first with their count, the rest behind "more". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FacetPanel(chips: List<EventChip>, selected: Set<String>, onToggle: (String) -> Unit) {
  var all by rememberSaveable { mutableStateOf(false) }
  val (shown, more) = remember(chips, selected, all) { EventIndex.shown(chips, selected, if (all) Int.MAX_VALUE else EventIndex.SHOWN) }
  Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = Corners.card, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
    FlowRow(
      Modifier.heightIn(max = 208.dp).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      itemVerticalAlignment = Alignment.CenterVertically,
    ) {
      // The panel is a card already: its empty line stays a line, not a card in it.
      if (shown.isEmpty()) Text(stringResource(R.string.events_facet_none), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 12.dp))
      shown.forEach { chip ->
        FilterChip(
          selected = chip.value in selected,
          onClick = { onToggle(chip.value) },
          label = { Text(stringResource(R.string.events_chip, chip.value, chip.count), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = 260.dp)) },
        )
      }
      if (more > 0) TextButton(onClick = { all = true }) { Text(stringResource(R.string.events_more, more)) }
      else if (all && chips.size > EventIndex.SHOWN) TextButton(onClick = { all = false }) { Text(stringResource(R.string.events_fewer)) }
    }
  }
}

@Composable
private fun subtitle(state: EventsUiState): String =
  when (state) {
    EventsUiState.NoCluster -> stringResource(R.string.events_state_no_cluster)
    is EventsUiState.Loading -> stringResource(R.string.events_state_loading, state.cluster)
    is EventsUiState.Failed -> stringResource(R.string.events_state_failed, state.cluster)
    is EventsUiState.Live -> {
      // A stream that follows the cluster says nothing; one that does not says how far behind it is.
      val behind =
        when {
          // The notice above the rows says it, with its time and why.
          state.problem != null -> null
          // Saved events carry their time, so they cannot pass for the current ones.
          state.stale && state.asOf != null ->
            stringResource(R.string.events_as_of, clockOf(Instant.ofEpochMilli(state.asOf), rememberNow()).text())
          state.stale -> stringResource(R.string.events_updating)
          state.connected -> null
          else -> stringResource(R.string.events_reconnecting)
        }
      // With a rail the cluster is named there.
      listOfNotNull(state.cluster.takeIf { !LocalPane.current.clusterInRail }, pluralStringResource(R.plurals.events_count, state.total, state.total), behind).joinToString(" · ")
    }
  }

@Composable
private fun EventList(state: EventsUiState.Live, tapped: String?, onClear: () -> Unit, fixes: Map<Fix, () -> Unit>, navigate: (NavKey) -> Unit, onTap: (String) -> Unit) {
  // One row of the page beside the list is marked: one row reads as one selection.
  val marked = markedRow(state.rows, LocalPane.current.selected, tapped)
  val now = rememberNow()
  val list = rememberLazyListState()
  // Rows narrowed otherwise start again from their top, where the line that counts them is. Not
  // on the way back from an object, when they are the rows that were left.
  val narrowedBy by rememberUpdatedState(state.query)
  LaunchedEffect(list) { snapshotFlow { narrowedBy }.drop(1).collect { list.scrollToItem(0) } }
  // The lines of many objects that show them, by key.
  var unfolded by rememberSaveable { mutableStateOf(listOf<String>()) }
  val entries = remember(state.lines, unfolded) { state.lines.flatMap { entriesOf(it, open = it.key in unfolded) } }
  // An event seen again goes back to the top: the list keeps what it showed rather than follow it there.
  val keys = remember(state.talos != null, state.query.isEmpty, entries) { listOfNotNull("talos-state".takeIf { state.talos != null }, "narrowed".takeIf { !state.query.isEmpty }) + entries.map { it.key } }
  val placed = remember { Ref<List<String>>() }
  SideEffect {
    val before = placed.value
    placed.value = keys
    // A scroll the person is making wins: holding the place would stop a fling or a drag.
    if (before == null || list.isScrollInProgress) return@SideEffect
    val visible = list.layoutInfo.visibleItemsInfo.filter { it.index >= list.firstVisibleItemIndex }.map { it.key to it.offset }
    holdPlace(before, keys, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, visible)?.let { (index, scroll) -> list.requestScrollToItem(index, scroll) }
  }
  // The rows whose message shows whole, by key: a row scrolled away and back stays as it was left.
  var expanded by rememberSaveable { mutableStateOf(listOf<String>()) }
  LazyColumn(
    modifier = Modifier.fillMaxSize(),
    state = list,
    contentPadding = (if (LocalPane.current.compact) 4.dp else LIST_EDGE).let { side -> PaddingValues(start = side, end = side, top = 4.dp, bottom = 16.dp) },
    // Flat rows meet at their hairline; a phone's cards keep a gap.
    verticalArrangement = Arrangement.spacedBy(if (LocalPane.current.large && !LocalPane.current.compact) 0.dp else 4.dp),
  ) {
    // The Talos streams have no Retry of their own: each tries again by itself.
    state.talos?.let { talos -> item(key = "talos-state") { TalosNotes(talos, fixes - Fix.RETRY) } }
    if (!state.query.isEmpty) {
      item(key = "narrowed") {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(stringResource(R.string.events_shown, state.rows.size, state.unfiltered), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = 4.dp))
          TextButton(onClick = onClear, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.clear_filters)) }
        }
      }
    }
    itemsIndexed(entries, key = { _, it -> it.key }) { i, entry ->
      val row = entry.row
      val burst = entry.burst
      // A row out of sight marks the line it is folded in.
      val selected = if (burst == null) row.key == marked else !entry.open && burst.rows.any { it.key == marked }
      val press: (() -> Unit)? =
        if (burst != null) ({ unfolded = if (entry.open) unfolded - burst.key else unfolded + burst.key })
        else
          target(row)?.let { target ->
            {
              onTap(row.key)
              navigate(target)
            }
          }
      EventCard(entry, now, selected = selected, first = i == 0, whole = entry.key in expanded, onWhole = { expanded = if (entry.key in expanded) expanded - entry.key else expanded + entry.key }, onClick = press)
    }
  }
}

/** An item of the list: a [row]; the head of a [burst], which unfolds; or a row [under] an open one. */
internal data class EventEntry(val key: String, val row: EventRow, val burst: EventLine? = null, val open: Boolean = false, val under: EventLine? = null)

internal fun entriesOf(line: EventLine, open: Boolean): List<EventEntry> =
  when {
    !line.ofMany -> listOf(EventEntry("row|" + line.key, line.newest))
    open -> listOf(EventEntry(line.key, line.newest, burst = line, open = true)) + line.rows.map { EventEntry("row|" + it.key, it, under = line) }
    else -> listOf(EventEntry(line.key, line.newest, burst = line))
  }

/**
 * The row marked beside the page [shown] ([casa.nerds.lookout.navigation.PaneInfo.selected]): the
 * row the person [tapped] while it is still about that page, else the newest about it. Several
 * rows can open one object: the one pressed stays marked, not the newest.
 */
internal fun markedRow(rows: List<EventRow>, shown: List<String>, tapped: String?): String? {
  if (shown.isEmpty()) return null
  val about = { row: EventRow -> target(row)?.toString() in shown }
  return (rows.firstOrNull { it.key == tapped && about(it) } ?: rows.firstOrNull(about))?.key
}

/** The page an event opens: the object it is about, in its API group, or the machine for an event of Talos. Nodes and Namespaces have no namespace. */
internal fun target(row: EventRow): NavKey? {
  val name = row.objectName ?: return null
  val kind = row.objectKind ?: return null
  return if (kind == TalosEvents.KIND) MachineKey(row.talosNode, name) else ObjectKey(kind, row.namespace.takeUnless { kind in CLUSTER_SCOPED && row.objectGroup.let { it == null || it.endsWith(".k8s.io") } }, name, row.objectGroup)
}

@Composable
private fun EventCard(entry: EventEntry, now: Instant, selected: Boolean, first: Boolean, whole: Boolean, onWhole: () -> Unit, onClick: (() -> Unit)?) {
  val row = entry.row
  if (LocalPane.current.compact) {
    ListRow(
      onClick = onClick,
      enabled = onClick != null,
      selected = selected,
      edge = 4.dp,
      leading = { if (row.isWarning && entry.under == null) HealthGlyph(Health.WARN) else GlyphRoom() },
      trailing = if (entry.burst == null) null else ({ FoldChevron(entry.open) }),
    ) {
      if (entry.under == null) Text(row.reason, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
      if (entry.burst != null) Text(burstObjects(entry.burst), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      else row.objectName?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis) }
    }
    return
  }
  val lines: @Composable (Boolean) -> Unit = { marked -> if (entry.under == null) EventLines(entry, now, whole, onWhole, marked) else EventUnder(row, now, entry.under.namespaces.size > 1, marked) }
  // Larger than a phone a list's rows lie flat, its whole line pressed and marked, as in Search and on Now.
  if (LocalPane.current.large) {
    Column {
      if (!first && entry.under == null) Hairline()
      Box(Modifier.fillMaxWidth().rowLine(LIST_EDGE, Modifier.shownBeside(selected).tapWhen(onClick != null) { onClick?.invoke() }).padding(horizontal = 8.dp, vertical = 12.dp)) { lines(selected) }
    }
    return
  }
  Surface(
    color = if (row.isWarning && entry.under == null) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
    shape = Corners.card,
    // The events of the object that shows beside the list are marked.
    border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize(),
  ) {
    Box((if (selected) Modifier.semantics { this.selected = true } else Modifier).tapWhen(onClick != null) { onClick?.invoke() }.padding(12.dp)) { lines(false) }
  }
}

/** The kind of the objects of [burst], how many they are, and how long it took to say it of them all. */
@Composable
internal fun burstObjects(burst: EventLine): String {
  val many = pluralStringResource(R.plurals.events_burst, burst.objects, burst.newest.objectKind ?: stringResource(R.string.events_object), burst.objects)
  return burst.span?.let { stringResource(R.string.events_burst_over, many, ObjectFacts.age(it)) } ?: many
}

/** An object of an open line, which says the reason and the message: its name, age and count, and its namespace where the line has several. */
@Composable
internal fun EventUnder(row: EventRow, now: Instant, inNamespace: Boolean, marked: Boolean) {
  val tint = { c: Color -> if (marked) Color.Unspecified else c }
  CompositionLocalProvider(LocalContentColor provides if (marked) MaterialTheme.colorScheme.onPrimaryContainer else LocalContentColor.current) {
    Row(Modifier.heightIn(min = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
      GlyphRoom()
      Column(Modifier.weight(1f)) {
        Text(row.objectName.orEmpty(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = tint(MaterialTheme.colorScheme.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
        val more = listOfNotNull(row.namespace.takeIf { inNamespace }, "×${row.occurrences}".takeIf { row.occurrences > 1 })
        if (more.isNotEmpty()) Text(more.joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = tint(LookoutTheme.colors.textTertiary))
      }
      Text(ago(row.lastSeen, now), style = MaterialTheme.typography.labelSmall, color = tint(LookoutTheme.colors.textTertiary))
    }
  }
}

/** What an event says: its reason and age, its object or how many, its message, its count and namespace; all in [onPrimaryContainer] when [marked]. */
@Composable
private fun EventLines(entry: EventEntry, now: Instant, whole: Boolean, onWhole: () -> Unit, marked: Boolean) {
  val row = entry.row
  val burst = entry.burst
  val on = MaterialTheme.colorScheme.onPrimaryContainer
  val tint = { c: Color -> if (marked) on else c }
  CompositionLocalProvider(LocalContentColor provides tint(LocalContentColor.current)) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      if (row.isWarning) HealthGlyph(Health.WARN, Modifier.padding(top = 4.dp)) else GlyphRoom()
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(row.reason, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
          Text(ago(row.lastSeen, now), style = MaterialTheme.typography.labelSmall, color = tint(LookoutTheme.colors.textTertiary))
        }
        if (burst != null) Text(burstObjects(burst), style = MaterialTheme.typography.bodySmall, color = tint(MaterialTheme.colorScheme.onSurface))
        else if (row.objectName != null) {
          Text(
            "${row.objectKind?.lowercase() ?: stringResource(R.string.events_object)}/${row.objectName}",
            fontFamily = Mono,
            style = MaterialTheme.typography.bodySmall,
            color = tint(MaterialTheme.colorScheme.primary),
            maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis,
          )
        }
        if (row.message.isNotEmpty()) EventMessage(row.message, whole, onWhole, tint)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
          // Each object of a line of many has its own count.
          if (row.occurrences > 1 && burst == null) {
            Surface(shape = Corners.pill, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
              Text("×${row.occurrences}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
            }
          }
          val spread = burst?.namespaces?.size ?: 1
          val where = if (spread > 1) pluralStringResource(R.plurals.events_burst_namespaces, spread, spread) else row.namespace
          where?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = tint(LookoutTheme.colors.textTertiary)) }
        }
      }
      if (burst != null) FoldChevron(entry.open, Modifier.align(Alignment.CenterVertically), tint = tint(MaterialTheme.colorScheme.onSurfaceVariant))
    }
  }
}

/**
 * The message of an event: its first lines, and the rest on a tap of it when it is longer. A
 * message that fits takes no tap, which then opens the object like the rest of the card.
 */
@Composable
private fun EventMessage(message: String, whole: Boolean, onWhole: () -> Unit, tint: (Color) -> Color) {
  var cut by remember(message) { mutableStateOf(false) }
  val label = stringResource(if (whole) R.string.events_message_less else R.string.events_message_more)
  Column(if (whole || cut) Modifier.fillMaxWidth().clickable(onClickLabel = label, onClick = onWhole) else Modifier.fillMaxWidth()) {
    Text(
      message,
      style = MaterialTheme.typography.bodyMedium,
      color = tint(MaterialTheme.colorScheme.onSurfaceVariant),
      maxLines = if (whole) Int.MAX_VALUE else MESSAGE_LINES,
      overflow = TextOverflow.Ellipsis,
      onTextLayout = { if (!whole) cut = it.hasVisualOverflow },
    )
    if (whole || cut) Text(label, style = MaterialTheme.typography.labelLarge, color = tint(MaterialTheme.colorScheme.primary), modifier = Modifier.padding(top = 2.dp, bottom = 4.dp))
  }
}

/** Why the Talos events of followed machines do not come, one partial notice with a part per failure, and which machines are followed when not all are. */
@Composable
private fun TalosNotes(talos: TalosEventsState, fixes: Map<Fix, () -> Unit>) {
  if (talos.problems.isEmpty() && talos.followed >= talos.machines) return
  Column(Modifier.padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    talosEventsNotice(talos.problems, talos.followed)?.let { NoticeView(it, fixes = fixes) }
    if (talos.followed < talos.machines) NoticeView(Notice(Cause.INFO, txt(R.string.events_talos_capped, talos.followed, talos.machines), scope = Scope.SECTION))
  }
}

/** The padding of a full list of events, which its rows' whole lines reach over. */
private val LIST_EDGE = 16.dp

/** How many lines of a message show before it is opened whole. */
private const val MESSAGE_LINES = 3

private val CLUSTER_SCOPED = setOf("Node", "Namespace", "PersistentVolume", "StorageClass", "ClusterRole", "ClusterRoleBinding", "CustomResourceDefinition")

/** Events with no row to show: a note where the list would be, which a pull still reads again; [action] is what fills it. */
@Composable
private fun Empty(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { EmptyNote(text, action = action, onAction = onAction) }
}
