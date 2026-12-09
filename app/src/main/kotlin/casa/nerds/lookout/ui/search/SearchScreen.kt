package casa.nerds.lookout.ui.search

import casa.nerds.lookout.navigation.isSelected
import casa.nerds.lookout.navigation.OfferRest
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.LocalPageReads
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.ListSkeleton
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.components.PageBack
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.objects.CreateFlow
import casa.nerds.lookout.ui.objects.CreateRow
import casa.nerds.lookout.ui.objects.CreateStart
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.SearchHit
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.TalosFleetKey
import casa.nerds.lookout.ui.machines.CredentialsMark
import casa.nerds.lookout.ui.components.keyboardPadding
import casa.nerds.lookout.ui.theme.Mono
import casa.nerds.lookout.ui.components.KindColumn
import casa.nerds.lookout.ui.components.Health
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.kube.KindLabel
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.theme.Corners

/** [onBack] is null when Search is a tab, with nothing behind it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(initial: String, onBack: (() -> Unit)?, navigate: (NavKey) -> Unit, active: Boolean = true) {
  val app = LocalContext.current.applicationContext as LookoutApplication
  val page = LocalPageReads.current
  val viewModel: SearchViewModel = viewModel { SearchViewModel(app, page).apply { query.value = initial } }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val recents by app.recents.recents.collectAsStateWithLifecycle()
  val pins by app.recents.pins.collectAsStateWithLifecycle()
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
  // As a tab, the field takes the keyboard only once the swipe has settled on Search.
  val focusManager = LocalFocusManager.current
  // Beside another pane the page is read before anything is typed: the keyboard waits for a tap on the field.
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
  LaunchedEffect(active, beside) { if (active && !beside) focus.requestFocus() else if (!active) focusManager.clearFocus() }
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

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).keyboardPadding()) {
    Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(horizontal = side, vertical = 8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) PageBack(onBack)
        // A compact field gives the query its width: no mark in front, and its lines wrap.
        else if (!compact) Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.padding(start = 16.dp, end = 4.dp))
        // A field that turns compact wraps its lines: a new one, as a text field keeps the way it first scrolled.
        key(compact) {
        TextField(
          value = field,
          onValueChange = {
            val typed = if (compact) oneLine(it) else it
            field = typed
            viewModel.query.value = typed.text
          },
          // One line at any font size: the syntax is taught by the suggestion bar and the browse page.
          placeholder = { Text(stringResource(R.string.search_placeholder), maxLines = 1, overflow = TextOverflow.Ellipsis) },
          // Clearing goes back to the browse page, keyboard up for the next search.
          trailingIcon =
            if (field.text.isEmpty() || compact && !typing) null
            else ({
              IconButton(onClick = {
                viewModel.query.value = ""
                focus.requestFocus()
              }) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.search_clear)) }
            }),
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
          modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged { typing = it.isFocused },
        )
        }
      }
    }
    // The empty page says it in its first line; a search says what it waits for under the field.
    if (state.indexing && state.query.isNotBlank()) Reading(stringResource(if (state.talosScope) R.string.machine_reading_types else R.string.search_reading), Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    state.problem?.let { ReadFailed(it.text(), Modifier.padding(16.dp)) }
    if (state.notSearched.isNotEmpty()) {
      Text(stringResource(R.string.search_not_searched, state.notSearched.joinToString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
    if (state.notRead.isNotEmpty()) {
      Text(stringResource(R.string.search_not_read, state.notRead.joinToString()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }

    // Right after a switch the index is still the cluster before's: beside a page, never under the new name.
    val selectedKey = app.clusters.selected.collectAsStateWithLifecycle().value?.key
    if (beside && state.key != null && state.key != selectedKey) {
      ListSkeleton(Modifier.weight(1f))
    } else if (state.query.isBlank()) {
      // The empty page is a menu: each list shows two lines (five recent rows); its header offers the rest.
      var allKinds by rememberSaveable { mutableStateOf(false) }
      var allNamespaces by rememberSaveable { mutableStateOf(false) }
      var allRecent by rememberSaveable { mutableStateOf(false) }
      var kindsHidden by remember(state.kinds.size) { mutableIntStateOf(0) }
      var namespacesHidden by remember(state.namespaces.size) { mutableIntStateOf(0) }
      LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(side), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (!compact) item {
          // With a rail the cluster is named there.
          val rail = LocalPane.current.clusterInRail
          if (state.indexing) Reading(if (rail) stringResource(R.string.search_indexing_here) else stringResource(R.string.search_indexing, state.cluster.orEmpty()))
          else
            Text(
              if (rail) stringResource(R.string.search_indexed_here, state.indexed) else stringResource(R.string.search_indexed, state.indexed, state.cluster.orEmpty()),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (pins.isNotEmpty() && !compact) item { SectionHeader(stringResource(R.string.search_pinned)) }
        items(pins, key = { "p-$it" }) { key -> Row1(key.kind, key.name, key.namespace, selected = isSelected(key), shown = told[key.kind to key.name]) { navigate(key) } }
        if (state.kinds.isNotEmpty() && !compact) {
          item { SectionHeader(stringResource(R.string.search_browse), foldLabel(allKinds, kindsHidden, state.kinds.size)) { allKinds = !allKinds } }
          item {
            BrowseChips(state.kinds, allKinds, { kindsHidden = it }) { kind ->
              // Browsing reads the list, so the keyboard steps aside.
              focusManager.clearFocus()
              viewModel.query.value = "kind:${Search.short(kind)} "
            }
          }
          // Custom kinds can number in the hundreds: they are picked by typing, not shown all at once.
          // Talos resources live on the machines, not in the API server: their types are listed the same way.
          if (state.otherKinds > 0 || state.talos) item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              if (state.otherKinds > 0) LinkChip(stringResource(R.string.search_other_kinds, state.otherKinds)) { viewModel.query.value = "kind:" }
              if (state.talos) LinkChip(stringResource(R.string.fleet_talos_resources)) { viewModel.query.value = "talos:" }
            }
          }
        }
        if (state.namespaces.isNotEmpty() && !compact) {
          item { SectionHeader(stringResource(R.string.search_namespaces), foldLabel(allNamespaces, namespacesHidden, state.namespaces.size)) { allNamespaces = !allNamespaces } }
          item {
            BrowseChips(state.namespaces, allNamespaces, { namespacesHidden = it }, marked = { ns -> isSelected(ObjectKey("Namespace", null, ns)) }) { ns ->
              focusManager.clearFocus()
              viewModel.query.value = "ns:$ns "
            }
          }
        }
        val recent = recents.filter { it !in pins }
        if (recent.isNotEmpty() && !compact) item {
          SectionHeader(stringResource(R.string.search_recent), foldLabel(allRecent, (recent.size - RECENT_SHOWN).coerceAtLeast(0), recent.size)) { allRecent = !allRecent }
        }
        items(if (allRecent) recent else recent.take(RECENT_SHOWN), key = { "r-$it" }) { key -> Row1(key.kind, key.name, key.namespace, selected = isSelected(key), shown = told[key.kind to key.name]) { navigate(key) } }
        if (state.cluster != null && !compact) item { CreateRow(CreateStart("search", null)) { create(CreateStart("search", null)) } }
        if (!compact) item { Text(stringResource(R.string.search_paste_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)) }
      }
    } else {
      val openType: (TalosTypeHit) -> Unit = { navigate(TalosFleetKey(it.type, state.talosFilter)) }
      // The Talos types a search did not ask for close the list; the rest is one `talos:` away.
      val talosTypes: LazyListScope.() -> Unit = {
        items(state.talosTypes, key = { "t-${it.type}" }) { type -> TalosTypeRow(type, state.talosFilter) { openType(type) } }
        if (state.talosMore > 0) item(key = "t-more") { TextButton(onClick = { viewModel.query.value = "talos:${state.talosWord}" }) { Text(stringResource(R.string.search_talos_more, state.talosMore)) } }
      }
      if (state.kindChoices.isNotEmpty()) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(side), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          items(state.kindChoices, key = { "k-${it.group}/${it.kind}" }) { k ->
            KindRow(k) {
              focusManager.clearFocus()
              viewModel.query.value = Search.complete(state.query, "kind:${k.token}")
            }
          }
          talosTypes()
        }
      } else {
      // A compact list is its rows: the chips that narrow them belong to the full width.
      if (state.kindCounts.size > 1 && !compact) {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          item { FilterChip(selected = state.kindFilter == null, onClick = { viewModel.query.value = Search.withKind(state.query, null) }, label = { Text(stringResource(R.string.search_all, state.kindCounts.sumOf { it.second })) }) }
          items(state.kindCounts, key = { it.first }) { (kind, count) ->
            FilterChip(selected = state.kindFilter == kind, onClick = { viewModel.query.value = Search.withKind(state.query, kind.takeIf { it != state.kindFilter }) }, label = { Text("$kind $count") })
          }
        }
      }
      val cluster = stringResource(R.string.search_cluster_wide)
      // A list of one kind or one namespace offers to create there; what an object owns or a pod reads does not.
      val listed = Search.parse(state.query).takeIf { it.text.isEmpty() && (it.kind != null || it.namespace != null) && it.owner == null && it.uses == null }?.let { CreateStart("search ${it.kind} ${it.namespace}", it.namespace, it.kind) }
      LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(side), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // A compact list is its rows: creating belongs to the full width.
        if (listed != null && state.cluster != null && !compact) item(key = "create") { CreateRow(listed) { create(listed) } }
        if (!state.indexing && state.hits.isEmpty() && state.talosNamed == null && state.talosTypes.isEmpty() && (state.completions.isEmpty() || state.talosScope)) item {
          NothingFound(state, compact) { viewModel.query.value = "talos:" }
        }
        state.talosNamed?.let { type -> item(key = "t-${type.type}") { TalosTypeRow(type, state.talosFilter) { openType(type) } } }
        state.hits.forEachIndexed { i, hit ->
          // While browsing, a header starts each namespace (or kind) the list moves into.
          val group =
            when (state.groupBy) {
              Grouping.NAMESPACE -> hit.obj.namespace ?: cluster
              Grouping.KIND -> hit.obj.kind
              null -> null
            }
          val before = state.hits.getOrNull(i - 1)?.obj
          val changed = i == 0 || (if (state.groupBy == Grouping.KIND) before?.kind != hit.obj.kind else before?.namespace != hit.obj.namespace)
          if (group != null && changed) {
            item(key = "g-$group") { Text(group, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = if (i == 0) 0.dp else 16.dp, bottom = 2.dp, start = 8.dp)) }
          }
          item(key = "${hit.obj.group}/${hit.obj.kind}/${hit.obj.namespace}/${hit.obj.name}") {
            val target = ObjectKey(hit.obj.kind, hit.obj.namespace, hit.obj.name, hit.obj.group)
            Row1(hit.obj.kind, hit.obj.name, hit.obj.namespace.takeIf { state.groupBy != Grouping.NAMESPACE }, hit, showKind = state.groupBy != Grouping.NAMESPACE, selected = isSelected(target), shown = told[hit.obj.kind to hit.obj.name]) { navigate(target) }
          }
        }
        if (state.more > 0) item(key = "more") { TextButton(onClick = viewModel::showMore) { Text(stringResource(R.string.search_more, state.more)) } }
        talosTypes()
      }
      }
    }
    creating?.let { CreateFlow(it, navigate) { creating = null } }
    // On top of the keyboard, only while it is up: what completes the word, or the filters to start
    // one. A compact list is its rows: the chips belong to the full width.
    if (typing && WindowInsets.isImeVisible && !compact) SuggestionBar(state.completions.ifEmpty { TOKENS.filter { it !in state.query && (it != TALOS_TOKEN || state.talos) && (it != POOL_TOKEN || state.pools) } }) { token ->
      viewModel.query.value =
        if (token in TOKENS) state.query.let { q -> if (q.isEmpty() || q.endsWith(" ")) q + token else "$q $token" }
        else Search.complete(state.query, token)
    }
  }
}

/** A kind to pick: its name, and the API group and scope that tell same-named kinds apart. */
@Composable
private fun KindRow(k: KindChoice, onClick: () -> Unit) {
  Surface(onClick = onClick, shape = Corners.card, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
    Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
      Text(k.kind, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
      Text(
        listOf(k.group.ifEmpty { "core" }, stringResource(if (k.namespaced) R.string.search_kind_namespaced else R.string.search_kind_cluster)).joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/**
 * A Talos resource type, among the objects and as plain as one: "Talos" where their kind is, its
 * API group and what a tap reads under its name, then the lock mark of a type that holds secrets.
 * A compact row is its name and "Talos" under it, as [Row1]'s, the lock at its end.
 */
@Composable
private fun TalosTypeRow(type: TalosTypeHit, filter: String, onClick: () -> Unit) {
  val compact = LocalPane.current.compact
  val talos = stringResource(R.string.search_talos)
  val locked = type.locked?.let { stringResource(R.string.files_credentials, it.text()) }
  ListRow(
    onClick,
    edge = if (compact) 4.dp else 16.dp,
    gap = if (compact) COMPACT_GAP else 12.dp,
    inset = if (compact) COMPACT_INSET else 8.dp,
    leading = if (compact) { { Spacer(Modifier.width(GLYPH)) } } else { { KindColumn(talos) } },
    trailing = locked?.takeIf { compact }?.let { why -> { Icon(painterResource(R.drawable.ic_lock), contentDescription = why, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp).size(20.dp)) } },
  ) {
    Text(type.name, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
    if (compact) {
      Text(talos, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    } else {
      val where = if (filter.isEmpty()) stringResource(R.string.search_talos_where, type.group) else stringResource(R.string.search_talos_where_filtered, type.group, filter)
      Text(where, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      type.locked?.let { CredentialsMark(it, Modifier.padding(top = 2.dp)) }
    }
  }
}

/**
 * Why the list is empty. With Talos, a search for objects says where the machines' resources are
 * found. A [compact] list keeps its text off the pane's edges, and its way to the Talos resources
 * is a row as high as its words, which wrap there.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun NothingFound(state: SearchUiState, compact: Boolean, onTalos: () -> Unit) {
  val quiet = MaterialTheme.colorScheme.onSurfaceVariant
  Column(Modifier.padding(horizontal = if (compact) COMPACT_TEXT else 0.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    when {
      state.notFound != null -> Text(stringResource(R.string.search_not_found, state.notFound), color = quiet)
      // The line under the field already says this kind was not searched.
      state.kindNotSearched -> Unit
      !state.talosScope -> {
        Text(stringResource(R.string.search_none), color = quiet)
        if (state.talos) {
          Text(stringResource(R.string.search_none_talos), style = MaterialTheme.typography.bodySmall, color = quiet)
          if (compact) {
            ListRow(onTalos, edge = COMPACT_TEXT + 4.dp, inset = 0.dp, trailing = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.primary) }) {
              Text(stringResource(R.string.fleet_talos_resources), style = MaterialTheme.typography.labelLarge)
            }
          } else LinkChip(stringResource(R.string.fleet_talos_resources), onTalos)
        }
      }
      !state.talos -> Text(stringResource(R.string.search_talos_unpaired), color = quiet)
      state.problem == null -> Text(stringResource(R.string.talos_types_none), color = quiet)
    }
  }
}

private const val TALOS_TOKEN = "talos:"
private const val POOL_TOKEN = "pool:"

/** Filters a query can start with. */
private val TOKENS = listOf("kind:", TALOS_TOKEN, "ns:", "on:", POOL_TOKEN, "is:failing", "app=")

@Composable
private fun SuggestionBar(tokens: List<String>, onPick: (String) -> Unit) {
  Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      items(tokens, key = { it }) { token -> AssistChip(onClick = { onPick(token) }, label = { Text(token, fontFamily = Mono) }) }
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

/** A chip that opens another list rather than filtering this one. */
@Composable
private fun LinkChip(label: String, onClick: () -> Unit) {
  AssistChip(
    onClick = onClick,
    label = { Text(label) },
    trailingIcon = { Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
  )
}

/**
 * One chip per entry with its count, on two lines at most until [all]. [onHidden] gets how many
 * the two lines leave out. A tap on a chip browses it.
 */
@Composable
private fun BrowseChips(entries: List<Pair<String, Int>>, all: Boolean, onHidden: (Int) -> Unit, marked: @Composable (String) -> Boolean = { false }, onPick: (String) -> Unit) {
  ChipLines(if (all) Int.MAX_VALUE else CHIP_LINES, onHidden) {
    entries.forEach { (name, count) ->
      // The chip of what shows beside the list (the busiest namespace's page, at rest) is marked as its row would be.
      val mark = marked(name)
      AssistChip(
        onClick = { onPick(name) },
        colors = if (mark) AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.primaryContainer, labelColor = MaterialTheme.colorScheme.onPrimaryContainer) else AssistChipDefaults.assistChipColors(),
        border = if (mark) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else AssistChipDefaults.assistChipBorder(enabled = true),
        label = {
          Text(
            buildAnnotatedString {
              append(Search.short(name).takeIf { name.first().isUpperCase() } ?: name)
              withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append("  $count") }
            },
            fontFamily = Mono,
          )
        },
      )
    }
  }
}

/**
 * [content] laid out left to right in lines, at most [maxLines] of them; [onHidden] is told how
 * many items those lines leave out, once they are measured.
 */
@Composable
private fun ChipLines(maxLines: Int, onHidden: (Int) -> Unit, content: @Composable () -> Unit) {
  Layout(content) { measurables, constraints ->
    val gap = 8.dp.roundToPx()
    val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
    val lines = mutableListOf<MutableList<Placeable>>()
    var width = 0
    for (p in placeables) {
      if (lines.isEmpty() || (width > 0 && width + gap + p.width > constraints.maxWidth)) {
        lines += mutableListOf<Placeable>()
        width = 0
      }
      width += (if (width > 0) gap else 0) + p.width
      lines.last() += p
    }
    val shown = lines.take(maxLines)
    onHidden(placeables.size - shown.sumOf { it.size })
    val height = shown.sumOf { line -> line.maxOf { it.height } }
    layout(constraints.maxWidth, height) {
      var y = 0
      for (line in shown) {
        var x = 0
        for (p in line) {
          p.placeRelative(x, y)
          x += p.width + gap
        }
        y += line.maxOf { it.height }
      }
    }
  }
}

private const val CHIP_LINES = 2

/** The lines a compact field wraps its query on: it keeps the whole query in sight in 152 dp. */
private const val COMPACT_QUERY_LINES = 3

/** The room of a compact row's glyph, and between it and the name, as in a compact row of Now. */
private val GLYPH = 12.dp
private val COMPACT_GAP = 8.dp

/** How far a compact row keeps its glyph and its name from its ends: its name keeps 13 letters, as on Now. */
private val COMPACT_INSET = 4.dp

/** How far a compact list's empty state keeps its text inside the list's padding: 12 dp from the pane's edges. */
private val COMPACT_TEXT = 8.dp

/** [value] without line breaks: a compact field wraps its query, but it stays one line. */
private fun oneLine(value: TextFieldValue): TextFieldValue {
  if ('\n' !in value.text) return value
  val before = value.text.take(value.selection.start).count { it == '\n' }
  val text = value.text.replace("\n", "")
  return TextFieldValue(text, TextRange((value.selection.start - before).coerceIn(0, text.length)))
}

@Composable
private fun highlighted(name: String, hit: SearchHit?) = buildAnnotatedString {
  val r = hit?.matched
  if (r == null || r.last >= name.length) {
    append(name)
    return@buildAnnotatedString
  }
  append(name.substring(0, r.first))
  withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)) { append(name.substring(r.first, r.last + 1)) }
  append(name.substring(r.last + 1))
}

/**
 * An object found, pinned or opened lately: its kind in the first column ([KindColumn]), left out
 * where the search names the one kind listed, then its name and, under it, its namespace and what
 * else matched. A compact row gives the name its width: the kind goes on the line under it, on one
 * line, and a problem is the failure glyph at its end, read out by a screen reader. [shown] is the
 * name as a compact list tells it from a like one ([toldApart]).
 */
@Composable
private fun Row1(kind: String, name: String, namespace: String?, hit: SearchHit? = null, showKind: Boolean = true, selected: Boolean = false, shown: String? = null, onClick: () -> Unit) {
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
      if (compact) { { if (problem != null) HealthGlyph(Health.FAIL, Modifier.semantics { contentDescription = problem }, describe = false) else Spacer(Modifier.width(GLYPH)) } }
      else if (showKind) { { KindColumn(kind) } }
      else null,
    trailing = problem?.takeIf { !compact }?.let { problem -> { Text(problem, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 8.dp)) } },
  ) {
    // A name told apart from a like one starts where they part, its match still marked, and its end
    // is what gives way; a screen reader reads it whole.
    val full = highlighted(name, hit)
    val text = shown?.let { AnnotatedString("…") + full.subSequence(name.length - it.length + 1, name.length) } ?: full
    Text(
      text,
      fontFamily = Mono,
      style = MaterialTheme.typography.bodyMedium,
      maxLines = 1,
      softWrap = false,
      overflow = if (shown != null) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis,
      modifier = if (shown != null) Modifier.semantics { contentDescription = name } else Modifier,
    )
    if (compact) {
      if (showKind) Text(KindLabel.of(kind).replace('\n', ' '), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { contentDescription = kind })
    } else {
      val node = hit?.obj?.node?.let { stringResource(R.string.search_on_node, it) }
      val where = listOfNotNull(namespace, node, hit?.via).joinToString(" · ")
      if (where.isNotEmpty()) Text(where, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}
