package casa.nerds.lookout.ui.search

import casa.nerds.lookout.ui.now.NowNotices
import casa.nerds.lookout.ui.components.NoticeView
import androidx.annotation.StringRes
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.widthIn
import casa.nerds.lookout.ui.components.GlyphRoom
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.navigation.isSelected
import casa.nerds.lookout.navigation.OfferRest
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.components.StaleStrip
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.LocalPageReads
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.ListSkeleton
import casa.nerds.lookout.ui.components.KeepSideways
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.PageBack
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.objects.CreateFlow
import casa.nerds.lookout.ui.components.rememberActionsOff
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExtendedFloatingActionButton
import casa.nerds.lookout.ui.objects.CreateStart
import casa.nerds.lookout.ui.integrations.rememberViews
import casa.nerds.lookout.ui.machines.talosCount
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.SearchHit
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.TalosFleetKey
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.components.KindColumn
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.kube.KindLabel
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.theme.Corners

/**
 * Browse, and the search of the cluster's objects: with an empty field, every namespace and every
 * kind, a tap from its list; with a query, what it finds. [onBack] is null as a tab, with nothing
 * behind it. The keyboard comes up when the field is tapped, or when the magnifier of another tab
 * asked for it ([raise]), which [onRaised] then ends.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(initial: String, onBack: (() -> Unit)?, navigate: (NavKey) -> Unit, active: Boolean = true, raise: Boolean = false, onRaised: () -> Unit = {}) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val page = LocalPageReads.current
  val viewModel: SearchViewModel = viewModel { SearchViewModel(app, page).apply { ask(initial) } }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val replaced by viewModel.replaced.collectAsStateWithLifecycle()
  val recents by app.recents.recents.collectAsStateWithLifecycle()
  val pins by app.recents.pins.collectAsStateWithLifecycle()
  val views = rememberViews()
  val focus = remember { FocusRequester() }
  var typing by remember { mutableStateOf(false) }
  // Text set by a chip or handed over by another screen goes into the field, cursor at its end.
  // The field is compared with the query as it is at that moment, on the thread that types: the
  // results, or a query read a frame earlier, can be older than the last keys and would undo them.
  var field by remember { mutableStateOf(viewModel.query.value.let { TextFieldValue(it, TextRange(it.length)) }) }
  LaunchedEffect(viewModel) {
    viewModel.query.collect {
      val query = viewModel.query.value
      if (field.text != query) field = TextFieldValue(query, TextRange(query.length))
    }
  }
  val focusManager = LocalFocusManager.current
  val beside = LocalPane.current.beside
  // A compact list is its rows, the pinned and recent objects or what was found: the menu of kinds and namespaces belongs to the full width.
  val compact = LocalPane.current.compact
  val side = if (compact) 4.dp else 16.dp
  // A compact list cuts names in their middle: two that would read alike show where they part.
  val told =
    remember(compact, state.hits, pins, recents) {
      if (!compact) emptyMap()
      else {
        // Across kinds: the kind under a name is small, the name is what is read.
        val listed = state.hits.map { it.obj.kind to it.obj.name } + (pins + recents).map { it.kind to it.name }
        val shown = toldApart(listed.map { it.second })
        listed.mapNotNull { key -> shown[key.second]?.let { key to it } }.toMap()
      }
    }
  // The keyboard asked for comes once the swipe to this tab has settled, with the last query selected: typing replaces it.
  LaunchedEffect(active, raise) {
    if (active && raise) {
      field = field.copy(selection = TextRange(0, field.text.length))
      focus.requestFocus()
      onRaised()
    } else if (!active) focusManager.clearFocus()
  }
  // Back gives the query a row's arrow replaced, then leaves the list or the typing for the kinds, before it leaves the tab; beside a page, it is that page's.
  BackHandler(enabled = active && !beside && (replaced.isNotEmpty() || onBack == null && (typing || state.query.isNotEmpty()))) {
    focusManager.clearFocus()
    // The values of a filter close first, over the same query.
    if (state.touched == null && !viewModel.back()) viewModel.ask("")
  }
  // Beside the list, before the person opens anything: the first pinned object, else the last one opened, else the busiest namespace; with a query, the first found.
  OfferRest(state.key, settled = !state.indexing || state.problem != null, state.query.isBlank(), pins, recents, state.namespaces, state.hits) {
    if (state.query.isBlank()) pins + recents + listOfNotNull(state.namespaces.maxByOrNull { it.second }?.let { ObjectKey("Namespace", null, it.first) })
    else state.hits.map { ObjectKey(it.obj.kind, it.obj.namespace, it.obj.name, it.obj.group) }
  }
  var creating by rememberSaveable(stateSaver = CreateStart.Saver) { mutableStateOf<CreateStart?>(null) }
  // The search field lets go of the keyboard, so what is typed reaches the editor over it.
  val create = { start: CreateStart ->
    focusManager.clearFocus()
    creating = start
  }

  val start = remember(state.query, state.hits) { createStart(state.query, state.hits.map { it.obj.kind }.distinct()) }
  // Never over what is typed, in a compact list, which is its rows, or where changes are off.
  val creates = start != null && !typing && !compact && state.cluster != null && rememberActionsOff() == null
  val list = rememberLazyListState()
  val found = rememberSaveable(state.query, saver = LazyListState.Saver) { LazyListState() }
  // The last rows scroll clear of the button, as high as it is at this font.
  var button by remember { mutableIntStateOf(0) }
  val room = PaddingValues(start = side, top = side, end = side, bottom = if (creates) with(LocalDensity.current) { button.toDp() } + 16.dp else side)

  Box(Modifier.fillMaxSize()) {
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(horizontal = side, vertical = 8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) PageBack({ if (beside || !viewModel.back()) onBack() })
        // A compact field gives the query its width: no mark in front, and its lines wrap.
        else if (!compact) Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.padding(start = 16.dp, end = 4.dp))
        // A field that turns compact wraps its lines: a new one, as a text field keeps the way it first scrolled.
        key(compact) {
        TextField(
          value = field,
          onValueChange = {
            val typed = if (compact) oneLine(it) else it
            // The keyboard may only move the cursor or end a word it was composing, a moment after an arrow or a chip
            // changed the query: the text it hands over is then the one before, and nobody typed it.
            val changed = typed.text != field.text
            val rewritten = if (changed && isPaste(field.text, typed.text)) Search.rewritten(typed.text) else null
            val moved = !changed && typed.selection != field.selection
            field = typed
            if (changed) viewModel.ask(typed.text) else if (moved) viewModel.touch(typed.selection.start.takeIf { typed.selection.collapsed })
            // Back gives the pasted line again.
            rewritten?.let {
              field = TextFieldValue(it, TextRange(it.length))
              viewModel.narrow(it)
            }
          },
          // One line at any font size: the syntax is taught by the suggestion bar and the browse page.
          placeholder = { Text(stringResource(R.string.search_placeholder), maxLines = 1, overflow = TextOverflow.Ellipsis) },
          // Clearing goes back to the browse page, keyboard up for the next search.
          trailingIcon =
            if (field.text.isEmpty() || compact && !typing) null
            else ({
              IconButton(onClick = {
                viewModel.ask("")
                focus.requestFocus()
              }) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.search_clear)) }
            }),
          visualTransformation = rememberQueryColors(),
          singleLine = !compact,
          maxLines = if (compact) COMPACT_QUERY_LINES else 1,
          // Names and kinds are typed as they are: a keyboard correcting `pvc` into `PVC` finds nothing.
          // Keyboards correct nothing in an address, and offer `/` and `.` on their first page.
          // A compact field wraps, so its key is no new line: Done puts the keyboard away, as a single line's does.
          keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = if (compact) ImeAction.Done else ImeAction.Default),
          keyboardActions = if (compact) KeyboardActions(onDone = { focusManager.clearFocus() }) else KeyboardActions.Default,
          colors =
            TextFieldDefaults.colors(
              focusedContainerColor = Color.Transparent,
              unfocusedContainerColor = Color.Transparent,
              focusedIndicatorColor = Color.Transparent,
              unfocusedIndicatorColor = Color.Transparent,
            ),
          modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged {
            typing = it.isFocused
            if (!typing) viewModel.touch(null)
          },
        )
        }
      }
    }
    // The empty page says it in its first line; a search says what it waits for under the field.
    if (state.indexing && state.query.isNotBlank()) Reading(stringResource(if (state.talosScope) R.string.machine_reading_types else R.string.search_reading), Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    val fixes = clusterFixes(navigate, viewModel::retry)
    StaleStrip(state.stale, fixes)
    state.problem?.let { ReadFailed(it.text(), Modifier.padding(16.dp)) }
    if (state.notSearched.isNotEmpty()) {
      Text(stringResource(R.string.search_not_searched, state.notSearched.joinToString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
    if (state.notRead.isNotEmpty()) {
      Text(stringResource(R.string.search_not_read, state.notRead.joinToString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
    if (state.podsUnread > 0) {
      Text(pluralStringResource(R.plurals.search_pods_unread, state.podsUnread, state.podsUnread), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }

    // Right after a switch the index is still the cluster before's: beside a page, never under the new name.
    val selectedKey = app.clusters.selected.collectAsStateWithLifecycle().value?.key
    if (beside && state.key != null && state.key != selectedKey) {
      ListSkeleton(Modifier.weight(1f))
    } else if (state.query.isBlank()) {
      var allNamespaces by rememberSaveable { mutableStateOf(false) }
      var allRecent by rememberSaveable { mutableStateOf(false) }
      val recent = recents.filter { it !in pins }
      val row: @Composable (ObjectKey) -> Unit = { key -> Row1(key.kind, key.name, key.namespace, selected = isSelected(key), shown = told[key.kind to key.name]) { navigate(key) } }
      LazyColumn(Modifier.weight(1f), state = list, contentPadding = room, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (compact) {
          items(pins, key = { "p-$it" }) { row(it) }
          items(recent.take(RECENT_SHOWN), key = { "r-$it" }) { row(it) }
          return@LazyColumn
        }
        item(key = "top") {
          // With a rail the cluster is named there.
          val rail = LocalPane.current.clusterInRail
          if (state.indexing) Reading(if (rail) stringResource(R.string.search_indexing_here) else stringResource(R.string.search_indexing, state.cluster.orEmpty()))
          else if (state.limited) NoticeView(NowNotices.limited(), fixes = fixes)
          else if (state.counted)
            Text(
              if (rail) stringResource(R.string.search_indexed_here, state.indexed) else stringResource(R.string.search_indexed, state.indexed, state.cluster.orEmpty()),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.namespaces.isNotEmpty()) item(key = "namespaces") {
          NamespaceChips(state.namespaces, allNamespaces, { allNamespaces = !allNamespaces }, marked = { ns -> isSelected(ObjectKey("Namespace", null, ns)) }, pinned = { ns -> ObjectKey("Namespace", null, ns) in pins }, onPin = { ns -> app.recents.togglePin(ObjectKey("Namespace", null, ns)) }) { ns ->
            focusManager.clearFocus()
            viewModel.ask("ns:$ns ")
          }
        }
        // Pinned and recent objects stay in one place, whether the person browses or is about to type.
        if (pins.isNotEmpty() || recent.isNotEmpty()) {
          item(key = "recent") {
            RecentChips(pins, recent, allRecent, { allRecent = !allRecent }, marked = { isSelected(it) }) { key ->
              focusManager.clearFocus()
              navigate(key)
            }
          }
          if (allRecent) {
            items(pins, key = { "p-$it" }) { row(it) }
            items(recent, key = { "r-$it" }) { row(it) }
          }
        }
        val sections = KindSection.of(state.kinds)
        items(sections, key = { it.first.name }) { (section, counts) ->
          KindRows(section, counts, state.failing) { kind ->
            // Browsing reads the list, so the keyboard steps aside.
            focusManager.clearFocus()
            viewModel.ask(Search.withKind("", state.kindWords[kind] ?: kind))
          }
        }
        // The screens of the integrations close their section, which is the last one.
        if (views.isNotEmpty() && !state.indexing) item(key = "views") {
          Column {
            if (sections.lastOrNull()?.first != KindSection.OTHER) SectionTitle(stringResource(KindSection.OTHER.title))
            views.forEach { view -> MoreKindsRow(view.title.text()) { navigate(view.key) } }
          }
        }
        // Custom kinds can number in the hundreds: they are picked by name, not shown all at once.
        // Talos resources live on the machines, not in the API server: their types are listed the same way.
        if (state.otherKinds > 0) item(key = "more kinds") { MoreKindsRow(stringResource(R.string.search_other_kinds, state.otherKinds)) { viewModel.ask("kind:") } }
        if (state.talos) item(key = "talos") { MoreKindsRow(stringResource(R.string.fleet_talos_resources)) { viewModel.ask(Search.talosTypes()) } }
        item(key = "hint") { Text(stringResource(R.string.search_paste_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp)) }
      }
    } else {
      val openType: (TalosTypeHit) -> Unit = { navigate(TalosFleetKey(it.type, state.talosFilter)) }
      // A list that keeps to one API does not say it on its rows.
      val talosTypes: LazyListScope.() -> Unit = {
        items(listOfNotNull(state.talosNamed) + state.talosTypes, key = { "t-${it.type}" }) { type ->
          TypeRow(TypeApi.TALOS.takeIf { !state.talosScope }, type.name, state.typeWord, if (state.talosFilter.isEmpty()) type.group else stringResource(R.string.search_talos_filtered, type.group, state.talosFilter), if (compact) null else talosCount(type.type, state.talosFilter)) { openType(type) }
        }
        if (state.talosMore > 0) item(key = "t-more") { TextButton(onClick = { viewModel.ask(Search.talosTypes(state.typeWord)) }) { Text(stringResource(R.string.search_talos_more, state.talosMore)) } }
      }
      val touched = state.touched
      if (touched != null) {
        val change = { value: String? ->
          focusManager.clearFocus()
          viewModel.ask(touched.replaced(value))
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(side), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          item(key = "without") { ValueRow(withoutFilter(touched), "", touched.without, named = false) { change(null) } }
          items(touched.values, key = { "v-${it.token}" }) { v -> ValueRow(v.name.substringAfter('='), v.filter, v.count) { change(v.token) } }
        }
      } else if (state.valueChoices.isNotEmpty()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(side), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          items(state.valueChoices, key = { "v-${it.token}" }) { v ->
            ValueRow(v.name, v.filter, v.count) {
              focusManager.clearFocus()
              viewModel.ask(Search.complete(state.query, v.token))
            }
          }
        }
      } else if (state.kindChoices.isNotEmpty()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(side), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          items(state.kindChoices, key = { "k-${it.group}/${it.kind}" }) { k ->
            TypeRow(TypeApi.KUBERNETES.takeIf { state.talosTypes.isNotEmpty() }, k.kind, state.typeWord, listOf(k.group.ifEmpty { "core" }, stringResource(if (k.namespaced) R.string.search_kind_namespaced else R.string.search_kind_cluster)).joinToString(" · ")) {
              focusManager.clearFocus()
              viewModel.ask(Search.complete(state.query, "kind:${k.token}"))
            }
          }
          talosTypes()
        }
      } else {
      // A compact list is its rows: the chips that narrow them belong to the full width.
      if (state.kindCounts.size > 1 && !compact) {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          item { FilterChip(selected = state.kindFilter == null, onClick = { viewModel.ask(Search.withKind(state.query, null)) }, label = { Text(stringResource(R.string.search_all, state.kindCounts.sumOf { it.second })) }) }
          items(state.kindCounts, key = { it.first }) { (kind, count) ->
            FilterChip(selected = state.kindFilter == kind, onClick = { viewModel.ask(Search.withKind(state.query, kind.takeIf { it != state.kindFilter })) }, label = { Text("$kind $count") })
          }
        }
      }
      // The Talos types may be read after the objects, and come in over them: a list at its top stays there.
      val types = listOfNotNull(state.kindNamed?.kind, state.talosNamed?.type) + state.talosTypes.map { it.type }
      var over by remember(found) { mutableStateOf(types) }
      if (types != over) {
        over = types
        Snapshot.withoutReadObservation { if (found.firstVisibleItemIndex == 0 && found.firstVisibleItemScrollOffset == 0) found.requestScrollToItem(0) }
      }
      LazyColumn(Modifier.weight(1f), state = found, contentPadding = room, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (!state.indexing && state.hits.isEmpty() && state.kindNamed == null && state.talosNamed == null && state.talosTypes.isEmpty() && (state.completions.isEmpty() || state.talosScope || state.emptied.isNotEmpty())) {
          item { NothingFound(state, compact) { viewModel.ask(Search.talosTypes()) } }
          val change = { query: String ->
            focusManager.clearFocus()
            viewModel.ask(query)
          }
          state.emptied.forEach { filter ->
            items(filter.values, key = { "v-${it.token}" }) { v -> ValueRow(v.name, v.filter, v.count) { change(filter.replaced(v.token)) } }
            if (filter.without > 0) item(key = "w-${filter.token}") { ValueRow(stringResource(R.string.search_without, filter.token), "", filter.without, named = false) { change(filter.replaced(null)) } }
          }
        }
        // What a tap opens parts the list: a type lists its objects, an object opens its page.
        val headed = state.typesOverObjects && !compact
        if (headed) item(key = "types") { GroupTitle(stringResource(R.string.search_types)) }
        state.kindNamed?.let { k ->
          item(key = "k-${k.group}/${k.kind}") {
            TypeRow(TypeApi.KUBERNETES, k.kind, state.typeWord, k.group.ifEmpty { "core" }, k.count) {
              focusManager.clearFocus()
              viewModel.narrow(k.query)
            }
          }
        }
        talosTypes()
        if (headed) item(key = "objects") { GroupTitle(stringResource(R.string.search_objects), Modifier.padding(top = 16.dp)) }
        state.closeTo?.let { word ->
          item(key = "close") { Text(stringResource(R.string.search_close, word), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = if (compact) 8.dp else 0.dp, vertical = 4.dp)) }
        }
        state.hits.forEach { hit ->
          item(key = rowKey(hit.obj)) {
            val target = ObjectKey(hit.obj.kind, hit.obj.namespace, hit.obj.name, hit.obj.group)
            Row1(hit.obj.kind, hit.obj.name, hit.obj.namespace.takeUnless { state.inNamespace }, hit, showKind = state.kindFilter == null, selected = isSelected(target), shown = told[hit.obj.kind to hit.obj.name], onNarrow = Search.within(hit.obj)?.let { within -> { viewModel.narrow(within) } }) { navigate(target) }
          }
        }
        if (state.more > 0) item(key = "more") { TextButton(onClick = viewModel::showMore) { Text(stringResource(R.string.search_more, state.more)) } }
      }
      }
    }
    creating?.let { CreateFlow(it, navigate) { creating = null } }
    // On top of the keyboard, only while it is up: what completes the word, or the filters to start
    // one. A compact list is its rows: the chips belong to the full width.
    // Where the page lists the values to pick, the bar would say them twice.
    if (typing && WindowInsets.isImeVisible && !compact && state.valueChoices.isEmpty() && state.touched == null) SuggestionBar(state.query, suggestions(state.query, state.completions, state.talos, state.pools, state.mixed, state.labelKeys)) { token ->
      viewModel.ask(pick(state.query, token))
    }
  }
    if (creates) {
      val shown = if (state.query.isBlank()) list else found
      val top by remember(shown) { derivedStateOf { shown.firstVisibleItemIndex == 0 && shown.firstVisibleItemScrollOffset == 0 } }
      // Its word goes once the list scrolls: less of the rows is under it.
      // The icon names it to a screen reader, as Material leaves the word out.
      ExtendedFloatingActionButton(
        text = { Text(stringResource(R.string.search_create)) },
        icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.search_create)) },
        onClick = { create(start) },
        expanded = top,
        modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)).onSizeChanged { button = it.height }.padding(16.dp),
      )
    }
  }
}

/** What the row that takes the filter [touched] out says. */
@Composable
private fun withoutFilter(touched: TouchedFilter): String =
  when (touched.name) {
    "ns:" -> stringResource(R.string.search_any_namespace)
    "on:" -> stringResource(R.string.search_any_machine)
    "pool:" -> stringResource(R.string.search_any_pool)
    "kind:" -> stringResource(R.string.search_any_kind)
    else -> stringResource(R.string.search_without, touched.token)
  }

/** A value of [filter] to pick: its [name], in mono when it is one of the cluster ([named]), how many objects are found in it, and the arrow that says a tap puts it in the field. */
@Composable
private fun ValueRow(name: String, filter: String, count: Int, named: Boolean = true, onClick: () -> Unit) {
  val compact = LocalPane.current.compact
  val counted =
    when (filter) {
      "on:" -> R.plurals.search_value_pods
      "pool:" -> R.plurals.search_value_nodes
      else -> R.plurals.search_value_objects
    }
  ListRow(
    onClick,
    edge = if (compact) 4.dp else 16.dp,
    trailing = if (compact) null else { { Icon(painterResource(R.drawable.ic_narrow), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp).size(24.dp)) } },
  ) {
    Text(name, fontFamily = if (named) Mono else null, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    Text(pluralStringResource(counted, count, count), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
  }
}

/** The API a type is of: [label] is what the kind column holds, [title] what a screen reader says. */
private enum class TypeApi(@StringRes val label: Int, @StringRes val title: Int) {
  KUBERNETES(R.string.search_api_kube, R.string.search_api_kubernetes),
  TALOS(R.string.search_api_talos, R.string.search_talos),
}

/** The title of a group of what was found. */
@Composable
private fun GroupTitle(text: String, modifier: Modifier = Modifier) =
  Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier.padding(bottom = 2.dp).semantics { heading() })

/**
 * A type, whose tap lists what is of it, laid out as an object ([Row1]): its [api] where an object
 * has its kind, null in a list of one API, then its [name] with [word] marked in it, [where] it is
 * from under it, and how many objects it has at its end. A compact row is its name, and its API or
 * where it is from under it.
 */
@Composable
private fun TypeRow(api: TypeApi?, name: String, word: String, where: String, count: Int? = null, onClick: () -> Unit) {
  val compact = LocalPane.current.compact
  val title = api?.let { stringResource(it.title) }
  val label = api?.let { stringResource(it.label) }
  val quiet = MaterialTheme.colorScheme.onSurfaceVariant
  ListRow(
    onClick,
    edge = if (compact) 4.dp else 16.dp,
    gap = if (compact) COMPACT_GAP else 12.dp,
    inset = if (compact) COMPACT_INSET else 8.dp,
    leading =
      if (compact) { { GlyphRoom(GLYPH) } }
      else if (label != null && title != null) { { KindColumn(label, Modifier.semantics { contentDescription = title }) } }
      else null,
    trailing =
      count?.takeIf { !compact }?.let { n ->
        val said = pluralStringResource(R.plurals.search_value_objects, n, n)
        ({ Text(n.toString(), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = quiet, modifier = Modifier.padding(end = 12.dp).semantics { contentDescription = said }) })
      },
  ) {
    val at = if (word.isEmpty()) -1 else name.indexOf(word, ignoreCase = true)
    Text(marked(name, if (at < 0) emptyList() else listOf(at until at + word.length), selected = false), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    Text(if (compact) title ?: where else where, style = MaterialTheme.typography.labelSmall, color = quiet)
  }
}

/**
 * Why the list is empty, as a note. With Talos, a search for objects opens where the machines'
 * resources are found. A [compact] list keeps it on the rows' edge, inside the list's padding.
 */
@Composable
private fun NothingFound(state: SearchUiState, compact: Boolean, onTalos: () -> Unit) {
  Column(Modifier.padding(horizontal = if (compact) 8.dp else 0.dp)) {
    when {
      state.notFound != null -> EmptyNote(stringResource(R.string.search_not_found, state.notFound))
      // The line under the field already says this kind was not searched.
      state.kindNotSearched -> Unit
      !state.talosScope -> {
        // Talos resources are found by their type, not by their id: the note opens them.
        if (state.talos) EmptyNote(stringResource(R.string.search_none), action = stringResource(R.string.fleet_talos_resources), onAction = onTalos)
        else EmptyNote(stringResource(R.string.search_none))
      }
      !state.talos -> EmptyNote(stringResource(R.string.search_talos_unpaired))
      state.problem == null -> EmptyNote(stringResource(R.string.talos_types_none))
    }
  }
}

@Composable
private fun SuggestionBar(query: String, tokens: List<String>, onPick: (String) -> Unit) {
  // A row keeps its first chip in view by key: a new list starts at its own first chip.
  val row = rememberLazyListState()
  LaunchedEffect(tokens) { row.scrollToItem(0) }
  Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    LazyRow(state = row, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      items(tokens, key = { it }) { token ->
        AssistChip(onClick = { onPick(token) }, label = { Text(chipText(token, query, tokens), fontFamily = Mono, modifier = Modifier.semantics { contentDescription = token }) })
      }
    }
  }
}

private const val RECENT_SHOWN = 5

/** A section title, with what folds or unfolds its list on the same line. */
@Composable
private fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
  SectionTitle(title, trailing = if (action != null) ({ TextButton(onClick = onAction) { Text(action) } }) else null)
}

/** "See all (N)" while some are left out, "Show fewer" once all are shown, nothing when all fit. */
@Composable
private fun foldLabel(all: Boolean, hidden: Int, total: Int): String? =
  when {
    all -> stringResource(R.string.search_show_fewer)
    hidden > 0 -> stringResource(R.string.search_see_all, total)
    else -> null
  }

/**
 * The namespaces with their counts, the busiest first: one line that scrolls sideways past the
 * page's edges, or every one with [all] ([onAll] changes it). A tap on a chip browses it, a long
 * press pins its namespace to Now, or takes the pin off ([onPin]).
 */
@Composable
private fun NamespaceChips(namespaces: List<Pair<String, Int>>, all: Boolean, onAll: () -> Unit, marked: @Composable (String) -> Boolean, pinned: (String) -> Boolean, onPin: (String) -> Unit, onPick: (String) -> Unit) {
  val row = rememberLazyListState()
  Column {
    SectionHeader(stringResource(R.string.search_namespaces), foldLabel(all, if (row.scrolls()) 1 else 0, namespaces.size), onAll)
    val chip: @Composable (Pair<String, Int>) -> Unit = { (name, count) -> NamespaceChip(name, count, marked(name), pinned(name), { onPin(name) }) { onPick(name) } }
    if (all) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { namespaces.forEach { chip(it) } }
    else ChipLine(row) { items(namespaces, key = { it.first }) { chip(it) } }
  }
}

/**
 * The [pins], then the [recent] objects, the last opened first: one line that scrolls sideways as
 * the namespaces', or with [all] their rows, which the page lists under the title. A tap opens one.
 */
@Composable
private fun RecentChips(pins: List<ObjectKey>, recent: List<ObjectKey>, all: Boolean, onAll: () -> Unit, marked: @Composable (ObjectKey) -> Boolean, onPick: (ObjectKey) -> Unit) {
  val row = rememberLazyListState()
  // What was opened last comes in view: a row keeps its first chip in place by its key.
  LaunchedEffect(recent.firstOrNull()) { row.scrollToItem(0) }
  Column {
    SectionHeader(stringResource(if (recent.isEmpty()) R.string.search_pinned else R.string.search_recent), foldLabel(all, if (row.scrolls()) 1 else 0, pins.size + recent.size), onAll)
    if (!all) ChipLine(row) {
      items(pins, key = { "p-$it" }) { key -> ObjectChip(key, pinned = true, marked(key)) { onPick(key) } }
      items(recent, key = { "r-$it" }) { key -> ObjectChip(key, pinned = false, marked(key)) { onPick(key) } }
    }
  }
}

/** Whether the row holds more than its width shows. */
@Composable
private fun LazyListState.scrolls(): Boolean = remember(this) { derivedStateOf { canScrollForward || canScrollBackward } }.value

/** Chips on one line that scrolls sideways to the edges of the page. */
@Composable
private fun ChipLine(state: LazyListState, chips: LazyListScope.() -> Unit) {
  LazyRow(Modifier.bleed(16.dp).nestedScroll(KeepSideways), state = state, contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = chips)
}

/** An object to open again: its kind in short, then its name, cut in its middle past [CHIP_NAME]; a pin before a [pinned] one. */
@Composable
private fun ObjectChip(key: ObjectKey, pinned: Boolean, mark: Boolean, onClick: () -> Unit) {
  val said = listOfNotNull(stringResource(R.string.search_pinned).takeIf { pinned }, key.kind, key.name, key.namespace).joinToString(", ")
  BrowseChip(mark, onClick, Modifier.semantics { contentDescription = said }, if (pinned) { { Icon(painterResource(R.drawable.ic_pin_filled), contentDescription = null, modifier = Modifier.size(20.dp)) } } else null) {
    Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(Search.short(key.kind), fontFamily = Mono, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(key.name, fontFamily = Mono, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.widthIn(max = CHIP_NAME))
    }
  }
}

/** The widest name of a chip: two chips still show on a phone. */
private val CHIP_NAME = 160.dp

/** Laid out [by] past each side of its parent, for a row that scrolls to the edges of the page. */
private fun Modifier.bleed(by: Dp): Modifier = layout { measurable, constraints ->
  val more = by.roundToPx() * 2
  val placeable = measurable.measure(constraints.copy(minWidth = constraints.minWidth + more, maxWidth = constraints.maxWidth + more))
  layout(placeable.width - more, placeable.height) { placeable.place(-more / 2, 0) }
}

@Composable
private fun NamespaceChip(name: String, count: Int, mark: Boolean, pinned: Boolean, onPin: () -> Unit, onClick: () -> Unit) {
  BrowseChip(mark, onClick, onLong = onPin, longLabel = stringResource(if (pinned) R.string.search_unpin else R.string.search_pin), leading = if (pinned) { { Icon(painterResource(R.drawable.ic_pin_filled), contentDescription = stringResource(R.string.search_pinned), modifier = Modifier.size(20.dp)) } } else null) {
    Text(
      buildAnnotatedString {
        append(name)
        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append("  $count") }
      },
      fontFamily = Mono,
    )
  }
}

/**
 * A chip of the browse page. The one of what shows beside the list, at rest the busiest
 * namespace's page, is [mark]ed as its row would be. A long press does [onLong], named by
 * [longLabel] for a screen reader.
 */
@Composable
private fun BrowseChip(mark: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, onLong: (() -> Unit)? = null, longLabel: String? = null, label: @Composable () -> Unit) {
  val colors = MaterialTheme.colorScheme
  val ink = if (mark) colors.onPrimaryContainer else colors.onSurface
  Surface(
    shape = AssistChipDefaults.shape,
    color = if (mark) colors.primaryContainer else Color.Transparent,
    contentColor = ink,
    border = if (mark) BorderStroke(2.dp, colors.primary) else AssistChipDefaults.assistChipBorder(enabled = true),
    modifier = modifier.minimumInteractiveComponentSize().clip(AssistChipDefaults.shape).combinedClickable(role = Role.Button, onLongClickLabel = longLabel, onLongClick = onLong, onClick = onClick).then(if (mark) Modifier.semantics { selected = true } else Modifier),
  ) {
    Row(Modifier.heightIn(min = AssistChipDefaults.Height).padding(start = if (leading != null) 8.dp else 16.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      if (leading != null) CompositionLocalProvider(LocalContentColor provides if (mark) ink else colors.primary) { leading() }
      ProvideTextStyle(MaterialTheme.typography.labelLarge) { label() }
    }
  }
}

/** The lines a compact field wraps its query on: it keeps the whole query in sight in 152 dp. */
private const val COMPACT_QUERY_LINES = 3

/** The room of a compact row's glyph, and between it and the name, as in a compact row of Now. */
private val GLYPH = 12.dp
private val COMPACT_GAP = 8.dp

/** How far a compact row keeps its glyph and its name from its ends: its name keeps 13 letters, as on Now. */
private val COMPACT_INSET = 4.dp

/** [value] without line breaks: a compact field wraps its query, but it stays one line. */
private fun oneLine(value: TextFieldValue): TextFieldValue {
  if ('\n' !in value.text) return value
  val before = value.text.take(value.selection.start).count { it == '\n' }
  val text = value.text.replace("\n", "")
  return TextFieldValue(text, TextRange((value.selection.start - before).coerceIn(0, text.length)))
}

/** The arrow that puts the machine or the namespace of a row into the field, as a browser's does a suggestion. Its 48 dp reach over the row's padding, so the row stays as tall as the others. */
@Composable
private fun NarrowButton(kind: String, name: String, selected: Boolean, onClick: () -> Unit) {
  IconButton(
    onClick,
    Modifier.layout { measurable, constraints ->
      val over = 8.dp.roundToPx()
      val placeable = measurable.measure(constraints)
      layout(placeable.width, placeable.height - 2 * over) { placeable.place(0, -over) }
    },
  ) {
    Icon(
      painterResource(R.drawable.ic_narrow),
      contentDescription = stringResource(if (kind == "Node") R.string.search_narrow_node else R.string.search_narrow_namespace, name),
      tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

/** [text] with [places] marked as the filter of a log marks its matches; underlined on a [selected] row, whose fill is the mark's. */
@Composable
private fun marked(text: String, places: List<IntRange>, selected: Boolean): AnnotatedString {
  val style = if (selected) SpanStyle(textDecoration = TextDecoration.Underline) else SpanStyle(background = MaterialTheme.colorScheme.primaryContainer, color = MaterialTheme.colorScheme.onPrimaryContainer)
  return buildAnnotatedString {
    append(text)
    for (place in places) if (place.last < text.length) addStyle(style, place.first, place.last + 1)
  }
}

/**
 * An object found, pinned or opened lately: its kind in the first column ([KindColumn]), left out
 * where the search names the one kind listed, then its name and, under it, its namespace and what
 * else matched. A compact row gives the name its width: the kind goes on the line under it, on one
 * line, and a problem is the failure glyph at its end, read out by a screen reader. [shown] is the
 * name as a compact list tells it from a like one ([toldApart]). [onNarrow] searches what a machine
 * or a namespace holds, from an arrow at the end of its row; a compact row has no room for it.
 * In a list of one kind ([showKind] is off) the namespace stands at the end of the name's line
 * ([NameAndPlace]); under the name as in any other list where there is more to say beside it.
 */
@Composable
private fun Row1(kind: String, name: String, namespace: String?, hit: SearchHit? = null, showKind: Boolean = true, selected: Boolean = false, shown: String? = null, onNarrow: (() -> Unit)? = null, onClick: () -> Unit) {
  val compact = LocalPane.current.compact
  val problem = hit?.obj?.problem
  ListRow(
    onClick,
    selected = selected,
    edge = if (compact) 4.dp else 16.dp,
    gap = if (compact) COMPACT_GAP else 12.dp,
    inset = if (compact) COMPACT_INSET else 8.dp,
    // A compact row starts with its glyph, as a compact row of Now: a problem's, else its room.
    leading =
      if (compact) { { if (problem != null) HealthGlyph(Health.FAIL, Modifier.semantics { contentDescription = problem }, describe = false) else GlyphRoom(GLYPH) } }
      else if (showKind) { { KindColumn(kind) } }
      else null,
    trailing =
      if (compact || problem == null && onNarrow == null) null
      else ({
        if (problem != null) Text(problem, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 8.dp))
        if (onNarrow != null) NarrowButton(kind, name, selected, onNarrow)
      }),
  ) {
    // A name told apart from a like one starts where they part, its match still marked, and its end
    // is what gives way; a screen reader reads it whole.
    val full = marked(name, hit?.matched.orEmpty(), selected)
    val text = shown?.let { AnnotatedString("…") + full.subSequence(name.length - it.length + 1, name.length) } ?: full
    val line: @Composable () -> Unit = {
      Text(
        text,
        fontFamily = Mono,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        softWrap = false,
        overflow = if (shown != null) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis,
        modifier = if (shown != null) Modifier.semantics { contentDescription = name } else Modifier,
      )
    }
    val node = hit?.obj?.node?.let { stringResource(R.string.search_on_node, it) }
    if (!compact && !showKind && namespace != null && node == null && hit?.via == null && problem == null) {
      NameAndPlace(line) { Text(marked(namespace, hit?.inNamespace.orEmpty(), selected), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      return@ListRow
    }
    line()
    if (compact) {
      if (!showKind && namespace != null) Text(namespace, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
      if (showKind) Text(KindLabel.of(kind).replace('\n', ' '), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { contentDescription = kind })
    } else {
      val where = listOfNotNull(namespace, node, hit?.via).joinToString(" · ")
      if (where.isNotEmpty()) Text(marked(where, if (namespace != null) hit?.inNamespace.orEmpty() else emptyList(), selected), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** A name and where it is on one line, [place] at its end; [place] goes under the [name] where the two do not fit, so no name is cut for it. */
@Composable
private fun NameAndPlace(name: @Composable () -> Unit, place: @Composable () -> Unit) {
  Layout({ Box { name() }; Box { place() } }, Modifier.fillMaxWidth()) { (nameOf, placeOf), constraints ->
    val room = constraints.copy(minWidth = 0, minHeight = 0)
    val where = placeOf.measure(room)
    val gap = 12.dp.roundToPx()
    if (nameOf.maxIntrinsicWidth(Constraints.Infinity) + gap + where.width <= constraints.maxWidth) {
      val said = nameOf.measure(room)
      val high = maxOf(said.height, where.height)
      layout(constraints.maxWidth, high) {
        said.placeRelative(0, (high - said.height) / 2)
        where.placeRelative(constraints.maxWidth - where.width, (high - where.height) / 2)
      }
    } else {
      val said = nameOf.measure(room)
      layout(constraints.maxWidth, said.height + where.height) {
        said.placeRelative(0, 0)
        where.placeRelative(0, said.height)
      }
    }
  }
}
