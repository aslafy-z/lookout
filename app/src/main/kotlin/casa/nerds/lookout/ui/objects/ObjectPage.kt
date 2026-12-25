package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.page.pageColumnCount
import casa.nerds.lookout.page.pageColumns
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.navigation.LocalPane
import casa.nerds.lookout.ui.components.PullToRead
import casa.nerds.lookout.ui.components.PageTabItem
import casa.nerds.lookout.ui.components.SecureWindow
import casa.nerds.lookout.ui.components.SensitiveCopies
import casa.nerds.lookout.ui.components.TabPager
import casa.nerds.lookout.ui.components.EmptyNote
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Verdict
import casa.nerds.lookout.kube.ConditionReadings
import casa.nerds.lookout.ui.components.readableWidth
import casa.nerds.lookout.ui.components.PageBack
import casa.nerds.lookout.ui.components.TitleWithHealth
import casa.nerds.lookout.ui.components.headerPadding
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.ui.components.STACKED_FONT
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.page.Unpacked
import casa.nerds.lookout.page.Packing
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.produceState
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import casa.nerds.lookout.page.MASK
import casa.nerds.lookout.page.Copies
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.page.PageModel
import casa.nerds.lookout.page.PagePart
import casa.nerds.lookout.page.PageSection
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.ui.components.FlatRows
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.saidOf
import casa.nerds.lookout.ui.components.HealthGlyph
import casa.nerds.lookout.ui.components.NoticeView
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.tapWhen
import casa.nerds.lookout.ui.components.rememberNow
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.health
import casa.nerds.lookout.ui.components.highlightedYaml
import casa.nerds.lookout.ui.components.rememberCollapsingHeader
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.store.PastedConfig
import casa.nerds.lookout.ui.intake.AddHeldConfig
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/**
 * The header of an object's page: Back, the name with the glyph of its [health] and what it is under it, both data, then the
 * copies of [copies] in one menu and [trailing], the markers of the page's state (the pin of a
 * Kubernetes object, how a Talos resource is kept current).
 */
@Composable
fun PageHeader(title: String, subtitle: String, copies: List<PageCopy>, onBack: () -> Unit, health: PageHealth? = null, trailing: @Composable RowScope.() -> Unit = {}) {
  Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    PageBack(onBack)
    Selectable(Modifier.weight(1f)) {
      Column {
        TitleWithHealth(health) { Text(title, fontFamily = Mono, style = MaterialTheme.typography.titleLarge, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.semantics { heading() }) }
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
      }
    }
    if (copies.isNotEmpty()) CopyMenu(title, copies)
    trailing()
  }
}

/**
 * The page of one object under its header, from its [model]: the [banners] and the [links] row,
 * the ways to the objects around it, then the tabs, Overview, the objects of [objects] when
 * given, the fields of a kind's [schema] when given, Metrics when [metrics] is given, Events when
 * the model has them (a failed read of them with [seeAccess] when a role may not list them), YAML, and last the [admission] tab when a check applies. The Overview holds the state of the object (the
 * headline, or its card with the [ways] to what tells more, then [state]: its alerts), [top], what only one kind has (a
 * rollout, tiles, pods), then the sections of the model. The header scrolls away with a tab's
 * content, the tab row stays. A pull reads the object again when [onPull] is given; [bottom]
 * goes under the tabs (the action bar and its sheets). A published host among the details is
 * handed to [browse], a field of the YAML tab opens its kind's page with [explain], and an event
 * about another object that object with [navigate]. The
 * [tab] shown, one of [PageTab], is the screen's to keep: it outlives a read that fails and the
 * page that comes back after it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageBody(
  model: PageModel,
  tab: String,
  onTab: (String) -> Unit,
  modifier: Modifier = Modifier,
  onPull: (() -> Unit)? = null,
  overview: LazyListState = rememberLazyListState(),
  banners: @Composable ColumnScope.() -> Unit = {},
  links: @Composable () -> Unit = {},
  ways: Map<Fix, () -> Unit> = emptyMap(),
  state: (@Composable ColumnScope.() -> Unit)? = null,
  top: LazyListScope.() -> Unit = {},
  metrics: (@Composable () -> Unit)? = null,
  objects: ObjectsTab? = null,
  resources: ObjectsTab? = null,
  schema: (@Composable () -> Unit)? = null,
  browse: (String) -> Unit = {},
  seeAccess: (() -> Unit)? = null,
  admission: AdmissionTab? = null,
  explain: ((ExplainKey) -> Unit)? = null,
  navigate: ((NavKey) -> Unit)? = null,
  bottom: @Composable () -> Unit = {},
) {
  val collapsing = rememberCollapsingHeader()
  val body =
    @Composable {
      Column(Modifier.fillMaxSize().nestedScroll(collapsing.connection)) {
        // The action bar keeps its height first; in a short window (a phone on its side) the header leaves the tab row and a
        // row of content above it, and shows the rest as the content scrolls it away.
        Column(Modifier.weight(1f)) {
          Column(with(collapsing) { Modifier.header() }.headerPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            banners()
            links()
          }
          PageTabs(model, tab, onTab, overview, ways, state, top, metrics, objects, resources, schema, browse, onPull, seeAccess, admission, explain, navigate)
        }
        bottom()
      }
    }
  if (onPull == null) Column(modifier) { body() } else PullToRead(onPull, modifier) { body() }
}

/**
 * The state an Overview starts with, then [more]: a headline that says it in a few words, with
 * what an object under way waits for in gray or the part of it that needs a look, or the card of
 * an object in trouble, with the [ways] to what tells more. The glyph of the state is beside the name of the page, on every tab.
 */
@Composable
private fun PageState(model: PageModel, ways: Map<Fix, () -> Unit>, more: (@Composable ColumnScope.() -> Unit)?) {
  Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    val card = model.failure
    if (card != null) NoticeView(card, fixes = ways, now = rememberNow())
    else if (model.headline != null || model.problem != null) {
      Selectable {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          model.headline?.let { Text(it.text(), style = MaterialTheme.typography.headlineSmall) }
          model.problem?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
      }
    }
    model.part?.let { PartLine(it, ways[Fix.RESOURCES]) }
    more?.invoke(this)
  }
}

/** What needs a look among the things the page lists, with its glyph; a tap goes [onOpen] to it when the page has the way. */
@Composable
private fun PartLine(part: PagePart, onOpen: (() -> Unit)?) {
  Row(
    (if (onOpen != null) Modifier.clickable(onClick = onOpen).heightIn(min = 48.dp) else Modifier).fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    HealthGlyph(part.health.health, size = 12.dp)
    Text(part.said.text(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    if (onOpen != null) OpensChevron()
  }
}

/** The tabs of a page, swiped between. A page remembers its tab by what it is: Metrics may come later. */
@Composable
private fun ColumnScope.PageTabs(
  model: PageModel,
  tab: String,
  onTab: (String) -> Unit,
  overview: LazyListState,
  ways: Map<Fix, () -> Unit>,
  state: (@Composable ColumnScope.() -> Unit)?,
  top: LazyListScope.() -> Unit,
  metrics: (@Composable () -> Unit)?,
  objects: ObjectsTab?,
  resources: ObjectsTab?,
  schema: (@Composable () -> Unit)?,
  browse: (String) -> Unit,
  onPull: (() -> Unit)?,
  seeAccess: (() -> Unit)?,
  admission: AdmissionTab?,
  explain: ((ExplainKey) -> Unit)?,
  navigate: ((NavKey) -> Unit)?,
) {
  val events = model.events
  val keys = PageTab.keys(resources = resources != null, instances = objects != null, schema = schema != null, metrics = metrics != null, events = events != null, admission = admission != null)
  // Events not read say so on their tab, which then counts nothing.
  val eventCount = events?.size?.takeIf { model.eventsFailure == null }
  val items =
    keys.map { k ->
      when (k) {
        PageTab.OVERVIEW -> PageTabItem(stringResource(R.string.object_overview))
        PageTab.METRICS -> PageTabItem(stringResource(R.string.object_metrics))
        PageTab.INSTANCES -> PageTabItem(objects?.label.orEmpty(), objects?.enabled ?: true)
        PageTab.RESOURCES -> PageTabItem(resources?.label.orEmpty(), resources?.enabled ?: true)
        PageTab.SCHEMA -> PageTabItem(stringResource(R.string.object_schema))
        PageTab.ADMISSION -> admission?.item ?: PageTabItem("")
        PageTab.EVENTS -> PageTabItem(eventCount?.let { stringResource(R.string.object_events, it) } ?: stringResource(R.string.tab_events), PageTab.enabled(eventCount))
        else -> PageTabItem(stringResource(R.string.object_yaml))
      }
    }
  // Metrics are read once their tab is shown.
  var metricsSeen by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(tab) { if (tab == PageTab.METRICS) metricsSeen = true }
  // The objects are listed once their tab is shown: the pager draws the tab next to the one shown too.
  var objectsSeen by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(tab) { if (tab == PageTab.INSTANCES) objectsSeen = true }
  TabPager(keys, items, tab, onTab) { key ->
    when (key) {
      PageTab.INSTANCES -> if (objectsSeen) objects?.content?.invoke()
      PageTab.RESOURCES -> resources?.content?.invoke()
      PageTab.SCHEMA -> schema?.invoke()
      PageTab.METRICS -> if (metricsSeen && metrics != null) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { metrics() }
      PageTab.EVENTS -> Events(events.orEmpty(), model.eventsFailure, seeAccess, onPull, of = model.title, navigate = navigate)
      PageTab.YAML -> YamlTab(model.yaml, model.maskedYaml, explain)
      PageTab.ADMISSION -> admission?.content?.invoke()
      else -> Overview(model, overview, ways, state, top, browse)
    }
  }
}

@Composable
private fun Overview(model: PageModel, list: LazyListState, ways: Map<Fix, () -> Unit>, state: (@Composable ColumnScope.() -> Unit)?, top: LazyListScope.() -> Unit, browse: (String) -> Unit) {
  val hasState = model.headline != null || model.problem != null || model.failure != null || model.part != null || state != null
  // A page has one masked section at most: the spec of a Talos type that holds a credential.
  var revealed by rememberSaveable { mutableStateOf(false) }
  val conditions = model.sections.filterIsInstance<PageSection.Conditions>().firstOrNull()
  val readings = remember(conditions?.conditions) { ConditionReadings.of(conditions?.conditions.orEmpty()) }
  // A condition that asks for a look and that nothing above tells is what the page is opened for: its section comes right under the state.
  val news = conditions != null && ConditionReadings.news(readings, conditions.told)
  val first: LazyListScope.() -> Unit = {
    if (hasState) item(key = "state") { PageState(model, ways, state) }
    if (news) conditionsSection("news", conditions.title, readings, conditions.told)
  }
  val sections: LazyListScope.(IntRange) -> Unit = { shown ->
    model.sections.forEachIndexed { i, section ->
      if (i !in shown || (news && section is PageSection.Conditions)) return@forEachIndexed
      when (section) {
        is PageSection.Facts ->
          if (section.rows.isNotEmpty()) {
            item(key = "s$i") { SectionTitle(section.title.text()) }
            item(key = "s$i-facts") { Facts(section.rows, section.urls, browse, section.copies) }
          }
        is PageSection.Conditions ->
          conditionsSection("s$i", section.title, readings, section.told)
        is PageSection.Values ->
          if (section.values.isNotEmpty() || section.empty != null) {
            val masked = section.masked
            item(key = "s$i") {
              if (masked == null) SectionTitle(section.title.text())
              else SectionTitle(section.title.text()) { TextButton(onClick = { revealed = !revealed }) { Text(stringResource(if (revealed) R.string.object_hide else R.string.object_show)) } }
            }
            when {
              masked != null && !revealed -> item(key = "s$i-masked") { Text(masked.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
              section.values.isEmpty() -> item(key = "s$i-empty") { section.empty?.let { EmptyNote(it.text()) } }
              // One item per key, so a ConfigMap of many keys is laid out as it scrolls. The list's
              // gap stands above each hairline, the row's own padding under it.
              else ->
                itemsIndexed(section.values, key = { _, v -> "s$i-v-" + v.key }) { j, v ->
                  Column {
                    if (j > 0) Hairline()
                    ValueRow(v, section.title.text(), sensitive = masked != null, bottom = 0.dp)
                  }
                }
            }
          }
      }
    }
  }
  BoxWithConstraints {
    // What the page puts above its sections (a rollout, tiles, pods), when it has any, keeps the first column.
    val hasTop = remember(top) { ItemCount().apply(top).count > 0 }
    val weights = model.sections.map { sectionWeight(it) }
    val width = if (LocalPane.current.large) maxWidth else 0.dp
    val columns = pageColumns(width, hasTop, weights)
    if (pageColumnCount(width) == 1 || columns.size + (if (hasTop) 1 else 0) < 2) {
      // One column in a wide pane (a page with no sections, a Helm release) keeps a reader's line.
      LazyColumn(Modifier.readableWidth(), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        first()
        top()
        sections(model.sections.indices)
      }
    } else {
      // Wide enough for two phone columns: each scrolls by itself, so a long list of keys does not push the state away, at the head of the first.
      Row(Modifier.fillMaxSize()) {
        if (hasTop) LazyColumn(Modifier.weight(1f), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          first()
          top()
        }
        columns.forEachIndexed { at, shown ->
          if (shown.isEmpty()) return@forEachIndexed
          val leads = at == 0 && !hasTop
          // A column of sections starts with a title, which brings its own gap: its top stands level with a card's.
          LazyColumn(Modifier.weight(1f), state = if (leads) list else rememberLazyListState(), contentPadding = PaddingValues(start = 16.dp, top = if (leads && hasState) 16.dp else 0.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (leads) first()
            sections(shown)
          }
        }
      }
    }
  }
}

/** How much room a section takes, in rows, to share the sections between columns. */
private fun sectionWeight(section: PageSection): Int =
  1 +
    when (section) {
      is PageSection.Facts -> section.rows.size
      // The rows that ask for a person, and the one that folds the others.
      is PageSection.Conditions -> ConditionReadings.of(section.conditions).count { it.verdict != Verdict.FINE && it.type !in section.told } * 2 + 1
      is PageSection.Values -> section.values.size.coerceAtLeast(1)
    }

/** Counts the items a page puts above its sections, without drawing them. */
private class ItemCount : LazyListScope {
  var count = 0

  override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
    count++
  }

  override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?, itemContent: @Composable LazyItemScope.(index: Int) -> Unit) {
    this.count += count
  }

  override fun stickyHeader(key: Any?, contentType: Any?, content: @Composable LazyItemScope.(Int) -> Unit) {
    count++
  }
}

/**
 * Keys and their values as one flat list, under the section named [section]; a [sensitive] list
 * copies as sensitive content.
 */
@Composable
fun ValueRows(values: List<KeyValue>, section: String, modifier: Modifier = Modifier, sensitive: Boolean = false) {
  FlatRows(values, modifier) { ValueRow(it, section, sensitive) }
}

/**
 * One key over its value, as a flat row; key and value select as one block. A long value folds
 * to what it says of itself until the row is tapped, a hidden one stays masked until shown. The
 * copy menu copies the value, the key, or both as `key=value`. [bottom] is the room under it.
 */
@Composable
fun ValueRow(v: KeyValue, section: String, sensitive: Boolean = false, bottom: Dp = 8.dp) {
  // Kept by section, key and whether it hides: a label and a Secret key of the same name are two rows.
  val id = "$section|${v.key}|${v.hidden}"
  var shown by rememberSaveable(id) { mutableStateOf(!v.hidden) }
  var open by rememberSaveable("$id|open") { mutableStateOf(false) }
  val value = v.value
  val text = v.drawn
  val packing = v.packing
  val folds = value != null && shown && v.folds && packing == null
  val gzip = v.gzip?.takeIf { shown }
  var unpacked by rememberSaveable("$id|unpacked") { mutableStateOf(false) }
  // At a large font, beside Hide and the copy, it would leave the words of the row a few letters.
  val stacked = LocalDensity.current.fontScale >= STACKED_FONT
  val unpack = @Composable { if (gzip != null) TextButton(onClick = { unpacked = !unpacked }) { Text(stringResource(if (unpacked) R.string.object_pack else R.string.object_unpack)) } }
  val secret = v.hidden || sensitive
  // Of a hidden value alone: a kubeconfig anyone may read carries no credentials.
  val config = remember(value) { value?.takeIf { v.hidden && PastedConfig.isKubeconfig(it) } }
  SecureWindow(secret && shown && value != null)
  SensitiveCopies(secret) {
    Column(Modifier.fillMaxWidth().tapWhen(folds) { open = !open }.heightIn(min = 56.dp).padding(top = 8.dp, bottom = bottom), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Selectable(Modifier.weight(1f)) {
          Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(v.key, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
              // The detail of a binary key names its compression itself.
              value == null -> v.detail?.let { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
              // A hidden value still says its size, as a Secret's keys are listed with theirs.
              !shown -> Text(listOfNotNull(MASK, v.detail?.text()).joinToString(" · "), fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
              // Compressed bytes read as noise: the row says what they are, and a copy takes them.
              packing != null -> Text(stringResource(if (packing.base64) R.string.object_value_packed_base64 else R.string.object_value_packed, packing.format, v.detail?.text().orEmpty()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
              folds -> v.detail?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
              v.yaml -> Text(highlightedYaml(text.orEmpty()), fontFamily = Mono, style = MaterialTheme.typography.bodySmall)
              // An empty value (a label that is only a key) draws no line of its own.
              text.isNullOrEmpty() -> Unit
              else -> Text(v.shown?.text() ?: text, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
            }
            if (shown && !folds && packing == null && v.clipped) Clipped(v)
          }
        }
        if (folds) FoldChevron(open)
        if (!stacked) unpack()
        if (v.hidden) {
          val word = stringResource(if (shown) R.string.object_hide else R.string.object_show)
          TextButton(onClick = { shown = !shown }, modifier = Modifier.saidOf(word, v.key)) { Text(word) }
        }
        if (value != null) {
          CopyMenu(
            v.key,
            Copies.keyValue(v.key, value),
            sensitive = sensitive || v.hidden,
          )
        }
      }
      if (folds && open) {
        Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
          Selectable(Modifier.padding(12.dp)) { Text(if (v.yaml) highlightedYaml(text.orEmpty()) else AnnotatedString(text.orEmpty()), fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
        }
        if (v.clipped) Clipped(v)
      }
      if (stacked) unpack()
      if (gzip != null && unpacked) UnpackedValue(v.key, gzip, sensitive || v.hidden)
      if (config != null) AddHeldConfig(v.key, config)
    }
  }
}

/** What the gzip value of [key] holds, as text with a copy of its own; [gzip] is its bytes as base64. */
@Composable
private fun UnpackedValue(key: String, gzip: String, sensitive: Boolean) {
  val read by produceState<Pair<Boolean, Unpacked?>>(false to null, gzip) { value = true to withContext(Dispatchers.Default) { Packing.gunzip(gzip) } }
  val (done, held) = read
  if (!done) return
  if (held == null) {
    Text(stringResource(R.string.object_unpack_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    return
  }
  val drawn = held.text.trimEnd('\n', '\r').take(KeyValue.SHOW_CHARS)
  val yaml = remember(key) { YAML_NAME.containsMatchIn(key) }
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = 12.dp)) {
      Selectable(Modifier.weight(1f).padding(vertical = 12.dp)) { Text(if (yaml) highlightedYaml(drawn) else AnnotatedString(drawn), fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
      CopyButton(stringResource(R.string.object_unpack_copy), sensitive = sensitive) { held.text }
    }
  }
  val note =
    when {
      !held.whole -> stringResource(R.string.object_unpack_cut, drawn.length, held.text.length)
      drawn.length < held.text.trimEnd('\n', '\r').length -> stringResource(R.string.object_value_clipped, drawn.length, held.text.length)
      else -> return
    }
  Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A key named as a YAML file, packed or not: `prometheus.yaml.gz`. */
private val YAML_NAME = Regex("\\.ya?ml(\\.|$)", RegexOption.IGNORE_CASE)

/** Says a value is drawn only in part: the copy menu and the YAML tab's copy take all of it. */
@Composable
private fun Clipped(v: KeyValue) {
  Text(stringResource(R.string.object_value_clipped, KeyValue.SHOW_CHARS, v.text?.length ?: 0), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The tabs of an object's page, by what they are: their places move when Metrics or Events come or go. */
/**
 * A tab after the Overview that lists objects of the page's own (the objects of the kind a
 * CustomResourceDefinition defines): its [label] with its count, whether it takes a tap, what a
 * pull on the page reads again ([refresh]), and its [content], drawn once the tab was shown.
 */
class ObjectsTab(val label: String, val enabled: Boolean, val refresh: () -> Unit, val content: @Composable () -> Unit)

object PageTab {
  const val OVERVIEW = "overview"
  const val METRICS = "metrics"
  const val EVENTS = "events"
  const val YAML = "yaml"
  const val INSTANCES = "instances"
  const val RESOURCES = "resources"
  const val SCHEMA = "schema"
  const val ADMISSION = "admission"

  /** The tabs of a page in their order: Admission comes last, after YAML, and only when a check applies (docs/ui.md "Tabs"). */
  fun keys(resources: Boolean, instances: Boolean, schema: Boolean, metrics: Boolean, events: Boolean, admission: Boolean): List<String> =
    listOfNotNull(OVERVIEW, RESOURCES.takeIf { resources }, INSTANCES.takeIf { instances }, SCHEMA.takeIf { schema }, METRICS.takeIf { metrics }, EVENTS.takeIf { events }, YAML, ADMISSION.takeIf { admission })

  /**
   * Whether a tab that counts its rows ("Events 0") takes a tap: not once they are read and
   * there are none, when it keeps its place, grayed. [count] is null while they are read and
   * when the read failed: the tab then opens on what it says of that.
   */
  fun enabled(count: Int?): Boolean = count == null || count > 0
}
