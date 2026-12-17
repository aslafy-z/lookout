package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.ui.logs.CopiesWithoutBreaks
import casa.nerds.lookout.ui.components.breakable
import casa.nerds.lookout.ui.components.breakableKind
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ClusterData
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.kube.CustomKind
import casa.nerds.lookout.kube.KindSchema
import casa.nerds.lookout.kube.KindSchemas
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.SchemaEntry
import casa.nerds.lookout.kube.SchemaLimit
import casa.nerds.lookout.kube.SchemaVersion
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.Hairline
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.PullToRead
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.StaleStrip
import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.ui.components.clusterFixes
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.machines.rememberClusterData
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant

/**
 * The Schema tab of a CustomResourceDefinition's page: the fields of one of its [versions], the
 * one stored first, the others a chip away. Shown, it keeps the versions of [defined], the kind
 * the definition defines, on the device as read at [held] (none when null), so the page that
 * explains the kind opens on them offline, unless the shelf was forgotten after [epoch], taken
 * before the definition was read ([ClusterData.schemaEpoch]).
 */
@Composable
internal fun CrdSchema(versions: List<SchemaVersion>, defined: CustomKind? = null, held: Long? = null, epoch: Int = 0) {
  val data = rememberClusterData()
  LaunchedEffect(data, versions, defined, held != null, epoch) { if (data != null && defined != null && held != null) data.holdCrdSchemas(defined.group, defined.kind, versions, held, epoch) }
  var chosen by rememberSaveable { mutableStateOf(KindSchemas.shownFirst(versions)?.name) }
  val shown = versions.firstOrNull { it.name == chosen } ?: KindSchemas.shownFirst(versions)
  val schema = shown?.schema
  val chips: @Composable () -> Unit = { if (versions.size > 1) VersionChips(versions.map { it.name to versionLabel(it) }, shown?.name) { chosen = it } }
  if (shown == null || schema == null) {
    Column(Modifier.fillMaxSize()) {
      chips()
      EmptyNote(stringResource(R.string.schema_none, shown?.name.orEmpty()), Modifier.padding(16.dp))
    }
  } else SchemaFields(schema, shown.name, top = chips)
}

@Composable
private fun versionLabel(v: SchemaVersion): String =
  when {
    !v.served -> stringResource(R.string.schema_version_not_served, v.name)
    v.deprecated -> stringResource(R.string.schema_version_deprecated, v.name)
    else -> v.name
  }

/** The versions a schema is read at, one chip each, the one shown selected; [versions] are each name with its label. */
@Composable
private fun VersionChips(versions: List<Pair<String, String>>, shown: String?, onChoose: (String) -> Unit) {
  Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    versions.forEach { (name, label) -> FilterChip(selected = name == shown, onClick = { onChoose(name) }, label = { Text(label) }) }
  }
}

/** A field shown at its [depth] under the root. */
private class FieldLine(val entry: SchemaEntry, val depth: Int)

/** The fields unfolded, by version, saved as `version` and path on one line each. */
private val openSaver =
  listSaver<androidx.compose.runtime.MutableState<Map<String, Set<String>>>, String>(
    save = { state -> state.value.flatMap { (version, paths) -> paths.map { "$version\n$it" } } },
    restore = { lines -> mutableStateOf(lines.groupBy({ it.substringBefore('\n') }, { it.substringAfter('\n') }).mapValues { it.value.toSet() }) },
  )

/**
 * The fields of [schema], as `kubectl explain` tells them: each a row with its name, type and
 * the start of its description, that a tap unfolds in place into all the schema says of it
 * (its path with Copy, its default, values, pattern, bounds, rules, what its extensions mean)
 * and its own fields under it. [field], a path, is unfolded with the fields above it and
 * scrolled to when the list opens.
 * What is unfolded is kept per [version] while the list shows. [top] goes above the fields.
 */
@Composable
internal fun SchemaFields(schema: KindSchema, version: String, field: String? = null, top: @Composable () -> Unit = {}) {
  val roots = remember(schema) { KindSchemas.fields(schema) }
  val found = remember(schema, field) { field?.let { KindSchemas.locate(schema, it) }.orEmpty() }
  var unfolded by rememberSaveable(saver = openSaver) { mutableStateOf(emptyMap()) }
  val open = unfolded[version] ?: found.toSet()
  val children = remember(schema) { HashMap<String, List<SchemaEntry>>() }
  val lines =
    remember(schema, open) {
      buildList {
        fun walk(level: List<SchemaEntry>, depth: Int) {
          level.forEach { e ->
            add(FieldLine(e, depth))
            if (e.path in open && e.opens) walk(children.getOrPut(e.path) { KindSchemas.children(schema, e) }, depth + 1)
          }
        }
        walk(roots, 0)
      }
    }
  val list = rememberLazyListState()
  // A field a link names is brought into view once, below what goes above the fields.
  LaunchedEffect(version, found) {
    val at = found.lastOrNull()?.let { target -> lines.indexOfFirst { it.entry.path == target } } ?: -1
    if (at >= 0) list.scrollToItem(at + 1)
  }
  LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = 8.dp)) {
    item(key = "top") { top() }
    if (roots.isEmpty()) item(key = "none") { EmptyNote(stringResource(R.string.schema_no_fields), Modifier.padding(16.dp)) }
    itemsIndexed(lines, key = { _, l -> l.entry.path }) { index, line ->
      val shown = line.entry.path in open
      FieldRow(line.entry, line.depth, shown, first = index == 0) { unfolded = unfolded + (version to if (shown) open - line.entry.path else open + line.entry.path) }
    }
  }
}

/** The indent of a field per level under the root, and the deepest level indented further. */
private val LEVEL = 12.dp
private const val DEEPEST = 6

@Composable
private fun FieldRow(e: SchemaEntry, depth: Int, open: Boolean, first: Boolean, onToggle: () -> Unit) {
  Column(Modifier.fillMaxWidth().padding(start = 16.dp + LEVEL * depth.coerceAtMost(DEEPEST), end = 16.dp)) {
    if (!first) Hairline()
    ListRow(onClick = onToggle, modifier = Modifier.bleed(), edge = BLEED, verticalAlignment = Alignment.Top, trailing = { FoldChevron(open, Modifier.padding(top = 2.dp, end = 8.dp)) }) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        Text(e.name, fontFamily = Mono, style = MaterialTheme.typography.titleSmall)
        Text(e.type, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (e.required) Text(stringResource(R.string.schema_required), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
      }
      if (!open && e.description.isNotEmpty()) Text(e.description.substringBefore("\n\n").replace('\n', ' '), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (open) FieldDetails(e)
  }
}

/** All the schema says of a field, under its row once unfolded. */
@Composable
internal fun FieldDetails(e: SchemaEntry) {
  Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    if (e.description.isNotEmpty()) Selectable { Text(e.description, style = MaterialTheme.typography.bodyMedium) }
    // The path breaks after its dots and slashes, and between the words of a long field name (`readiness|Probe`); a selection copies it without the break places.
    CopiesWithoutBreaks { Labelled(stringResource(R.string.schema_path), breakable(breakableKind(e.path)), trailing = { CopyButton(stringResource(R.string.schema_path_what)) { e.path } }) }
    e.default?.let { Labelled(stringResource(R.string.schema_default), it) }
    if (e.values.isNotEmpty()) Labelled(stringResource(R.string.schema_values), e.values.joinToString(", "))
    e.pattern?.let { Labelled(stringResource(R.string.schema_pattern), it) }
    e.format?.let { Labelled(stringResource(R.string.schema_format), it) }
    e.limits.forEach { Labelled(stringResource(limitLabel(it.kind)), it.text) }
    e.rules.forEach { r -> Labelled(stringResource(R.string.schema_rules), r.rule, under = r.message?.let { stringResource(R.string.schema_rule_message, it) }) }
    e.hints.forEach { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
  }
}

private fun limitLabel(kind: SchemaLimit.Kind): Int =
  when (kind) {
    SchemaLimit.Kind.RANGE -> R.string.schema_range
    SchemaLimit.Kind.LENGTH -> R.string.schema_length
    SchemaLimit.Kind.ITEMS -> R.string.schema_items
    SchemaLimit.Kind.KEYS -> R.string.schema_keys
  }

/** A value the schema gives, after its label in a column of its own; only the value is selectable. */
@Composable
private fun Labelled(label: String, value: String, under: String? = null, trailing: (@Composable () -> Unit)? = null) {
  Row(verticalAlignment = if (trailing != null) Alignment.CenterVertically else Alignment.Top) {
    // The label column grows with the font, so "Format" stays on one line at a large font.
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false, modifier = Modifier.width(LABEL * LocalDensity.current.fontScale).padding(top = 2.dp))
    Column(Modifier.weight(1f)) {
      Selectable { Text(value, fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
      under?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    trailing?.invoke()
  }
}

private val LABEL = 72.dp

/**
 * The page that explains a kind ([ExplainKey]), built-in or custom: its versions, the one the key
 * names or the preferred one shown, and its fields. A schema read once is kept on the device, so
 * the page opens on it offline.
 */
@Composable
fun ExplainScreen(key: ExplainKey, onBack: () -> Unit, navigate: (NavKey) -> Unit) {
  val data = rememberClusterData()
  var asked by remember { mutableIntStateOf(0) }
  val found by produceState<Explained?>(null, data, key, asked) { value = data?.let { Explained.of(it, key) } }
  val f = found
  var chosen by rememberSaveable(key) { mutableStateOf(key.version) }
  // A version from a link counts only when the kind serves it: it becomes a segment of a request path.
  val version = chosen?.takeIf { f != null && it in f.versions } ?: f?.versions?.firstOrNull()
  val read = remember(data, f, version) { if (f?.kind != null && version != null) data?.kindSchema(f.group, version, f.kind, f.plural) else null }
  val loaded: Loaded<KindSchema?> = read?.collectOnPage()?.value ?: Loaded()
  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    val group = f?.group ?: key.group
    ScreenHeader(f?.kind ?: key.kind, version?.let { v -> if (group.isNullOrEmpty()) v else "$group/$v" } ?: group, onBack, subtitleIsData = true)
    PullToRead({ read?.refresh(Priority.USER) ?: asked++ }, Modifier.weight(1f)) {
      val retry = { read?.refresh(Priority.USER) ?: asked++; Unit }
      when {
        data == null -> EmptyNote(stringResource(R.string.load_no_cluster), Modifier.padding(16.dp))
        f == null -> Reading(stringResource(R.string.explain_reading, key.kind), Modifier.padding(16.dp))
        f.kind == null && f.failed != null -> ReadFailed(f.failed, Modifier.padding(16.dp), seeAccess = clusterFixes(navigate, null)[Fix.SEE_ACCESS]) { asked++ }
        f.kind == null -> EmptyNote(stringResource(R.string.instances_unknown_kind, key.kind), Modifier.padding(16.dp))
        else -> {
          val chips: @Composable () -> Unit = {
            Column {
              if (f.versions.size > 1) VersionChips(f.versions.map { it to it }, version) { chosen = it }
              val error = loaded.error ?: f.failed
              if (error != null && loaded.value != null) StaleStrip(error.toNotice().stale(Instant.ofEpochMilli(loaded.fetchedAt)), clusterFixes(navigate, retry))
            }
          }
          val schema = loaded.value
          val error = loaded.error
          when {
            schema != null -> SchemaFields(schema, version.orEmpty(), key.field, top = chips)
            else ->
              Column(Modifier.fillMaxSize()) {
                chips()
                when {
                  error != null -> ReadFailed(error, Modifier.padding(16.dp), seeAccess = clusterFixes(navigate, null)[Fix.SEE_ACCESS], onRetry = retry)
                  loaded.fetchedAt > 0 -> EmptyNote(stringResource(R.string.explain_not_described, f.kind, version.orEmpty()), Modifier.padding(16.dp))
                  else -> Reading(stringResource(R.string.explain_reading, f.kind), Modifier.padding(16.dp))
                }
              }
          }
        }
      }
    }
  }
}

/**
 * The kind an [ExplainKey] names, as the catalog has it, with its versions; or, when the catalog
 * cannot be read (offline), as the schemas kept on the device have it, with [failed] saying why.
 * [kind] is null when the cluster serves no such kind and none is kept.
 */
internal class Explained(val kind: String?, val group: String, val plural: String?, val versions: List<String>, val failed: ReadFailure? = null) {
  companion object {
    suspend fun of(data: ClusterData, key: ExplainKey): Explained {
      val group = key.group ?: ResourceTypes.forKind(key.kind)?.group
      return try {
        val k = data.kindOf(key.kind, key.group) ?: return held(data, key, group, null)
        Explained(k.kind, k.type.group, k.type.plural, k.versions)
      } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
      } catch (e: Exception) {
        held(data, key, group, data.failure(e))
      }
    }

    private suspend fun held(data: ClusterData, key: ExplainKey, group: String?, failed: ReadFailure?): Explained {
      val kept = data.heldSchemaVersions(group, key.kind)
      val first = kept.firstOrNull() ?: return Explained(null, group.orEmpty(), null, emptyList(), failed)
      return Explained(key.kind, first.first, null, kept.filter { it.first == first.first }.map { it.second }, failed)
    }
  }
}
