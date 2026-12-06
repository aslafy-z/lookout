package casa.nerds.lookout.ui.machines

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.TalosResourceKey
import casa.nerds.lookout.talos.CosiResource
import casa.nerds.lookout.talos.SpecRow
import casa.nerds.lookout.talos.TalosGate
import casa.nerds.lookout.talos.TalosSpecRows
import casa.nerds.lookout.talos.TalosType
import casa.nerds.lookout.talos.TalosValues
import casa.nerds.lookout.ui.components.ActionBar
import casa.nerds.lookout.ui.components.ActionRole
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.CopyMenu
import casa.nerds.lookout.ui.components.LoadContent
import casa.nerds.lookout.ui.components.PageAction
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.ScrollEdge
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.agoPhrase
import casa.nerds.lookout.ui.components.clock
import casa.nerds.lookout.ui.components.highlightedYaml
import casa.nerds.lookout.ui.components.rememberPull
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One resource of a machine: its metadata, its labels, the top-level fields of its spec as
 * rows (what is nested stays folded until tapped) and its whole YAML. A watch keeps it current
 * where the machine allows one. The type passes [TalosGate] before anything is asked, and the
 * spec of a type it masks stays hidden, rows and YAML alike, until shown.
 */
@Composable
fun TalosResourceScreen(key: TalosResourceKey, onBack: () -> Unit) {
  val data = rememberClusterData()
  val catalog = data?.talosCatalog
  val type = loaded(catalog).value?.find(key.type)
  val read = remember(data, key.node, type, key.id) { if (data == null || type == null) null else data.talosResource(key.node, type, key.id) }
  val (_, pull) = rememberPull(read)
  // What the resource last held stays on the page when it goes away while shown.
  val last = remember(read) { Ref<CosiResource>() }
  val listState = rememberLazyListState()

  Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
    // A resource that goes by a key or a number is called by what its spec names it; its id is in the first card.
    val name = loaded(read).value?.resource?.let { r -> type?.takeIf { !TalosGate.masked(it) }?.let { TalosValues.title(it, r) } }
    ScreenHeader(name ?: key.id, "${key.machine} · ${key.type.substringBefore('.')}", onBack, titleIsData = true, subtitleIsData = true) { if (read != null) LiveMarker(loaded(read)) }
    ScrollEdge(listState)
    Box(Modifier.weight(1f)) {
      if (type == null) {
        // The catalog is still being read, could not be, or does not hold this type.
        LoadContent(catalog) { Text(stringResource(R.string.talos_type_refused), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp)) }
      } else {
        LoadContent(read) { found ->
          found.resource?.let { last.value = it }
          val shown = found.resource ?: last.value
          if (shown == null) Note(stringResource(R.string.talos_resource_none, type.name), Modifier.padding(20.dp)) else ResourcePage(type, shown, gone = found.resource == null, listState)
        }
      }
    }
    ActionBar(listOf(PageAction(stringResource(R.string.machines_refresh), ActionRole.READ, enabled = read != null, onClick = pull)))
  }
}

@Composable
private fun ResourcePage(type: TalosType, r: CosiResource, gone: Boolean, listState: LazyListState) {
  val masked = TalosGate.masked(type)
  var shown by rememberSaveable(r.id) { mutableStateOf(!masked) }
  var unfolded by rememberSaveable(r.id) { mutableStateOf(emptySet<String>()) }
  val rows by produceState<List<SpecRow>?>(null, r.yamlSpec) { value = withContext(Dispatchers.Default) { TalosSpecRows.of(r.yamlSpec) } }
  val yaml = remember(r, shown) { (r.metadataYaml() + if (shown) r.specYaml() else "spec: $MASK").trimEnd() }
  val now = Instant.now()

  LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    if (gone) item(key = "gone") { Text(stringResource(R.string.talos_resource_gone), style = MaterialTheme.typography.bodyMedium, color = LookoutTheme.colors.healthWarn, modifier = Modifier.padding(bottom = 8.dp)) }
    item(key = "meta") {
      Card {
        Field(stringResource(R.string.talos_meta_type), r.type.ifEmpty { type.type })
        Field(stringResource(R.string.talos_meta_namespace), r.namespace.ifEmpty { type.defaultNamespace })
        Field(stringResource(R.string.talos_meta_id), r.id)
        Field(stringResource(R.string.talos_meta_version), r.version)
        Field(stringResource(R.string.talos_meta_phase), r.phase)
        Field(stringResource(R.string.talos_meta_owner), r.owner)
        r.created?.let { Field(stringResource(R.string.talos_meta_created), stringResource(R.string.talos_time_ago, clock(it), agoPhrase(it, now)), copy = it.toString()) }
        r.updated?.let { Field(stringResource(R.string.talos_meta_updated), stringResource(R.string.talos_time_ago, clock(it), agoPhrase(it, now)), copy = it.toString()) }
      }
    }
    if (r.labels.isNotEmpty()) {
      item(key = "labels-title") { Title(stringResource(R.string.talos_labels)) }
      item(key = "labels") {
        Card {
          r.labels.toSortedMap().forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
              Selectable(Modifier.weight(1f)) {
                Column {
                  Text(k, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                  if (v.isNotEmpty()) Text(v, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium)
                }
              }
              CopyMenu(k, listOf(stringResource(R.string.copy_value) to { v }, stringResource(R.string.copy_key) to { k }, stringResource(R.string.copy_pair) to { "$k=$v" }))
            }
          }
        }
      }
    }
    item(key = "spec-title") {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Title(stringResource(R.string.talos_spec), Modifier.weight(1f))
        if (masked) TextButton(onClick = { shown = !shown }) { Text(stringResource(if (shown) R.string.object_hide else R.string.object_show)) }
      }
    }
    val fields = rows
    when {
      !shown -> item(key = "spec-masked") { Note(stringResource(R.string.talos_spec_masked)) }
      fields == null -> Unit
      fields.isEmpty() -> item(key = "spec-none") { Note(stringResource(R.string.talos_spec_no_rows)) }
      else ->
        item(key = "spec") {
          Card {
            fields.forEach { row ->
              val nested = row.nested
              if (nested == null) {
                // A count of bytes reads as a size, the exact count kept next to it and for the copy.
                val value = row.value.orEmpty()
                Field(row.key, TalosValues.size(row.key, value)?.let { stringResource(R.string.talos_size_of, it, value) } ?: value, mono = true, sensitive = masked, copy = value)
              } else {
                val open = row.key in unfolded
                Fold(row, open, sensitive = masked) { unfolded = if (open) unfolded - row.key else unfolded + row.key }
              }
            }
          }
        }
    }
    item(key = "yaml-title") {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Title(stringResource(R.string.talos_yaml), Modifier.weight(1f))
        CopyButton(stringResource(R.string.talos_yaml), sensitive = masked) { r.metadataYaml() + r.specYaml() }
      }
    }
    item(key = "yaml") {
      Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth()) {
        Selectable(Modifier.padding(12.dp)) { Text(highlightedYaml(yaml), fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
      }
    }
  }
}

@Composable
private fun Title(text: String, modifier: Modifier = Modifier) {
  Text(text, style = MaterialTheme.typography.titleSmall, modifier = modifier.padding(top = 12.dp, bottom = 4.dp))
}

@Composable
private fun Card(content: @Composable () -> Unit) {
  Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp)) { content() }
  }
}

/**
 * A name over its value, which is selectable, with the button that copies the value ([copy] when
 * it differs from what is shown). Nothing for an empty value.
 */
@Composable
private fun Field(label: String, value: String, mono: Boolean = false, sensitive: Boolean = false, copy: String = value) {
  if (value.isEmpty()) return
  Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(label, fontFamily = if (mono) Mono else null, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Selectable { Text(value, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium) }
    }
    CopyButton(label, sensitive = sensitive) { copy }
  }
}

/** A field of the spec that holds more than a value: its size until tapped, then its YAML. */
@Composable
private fun Fold(row: SpecRow, open: Boolean, sensitive: Boolean, onToggle: () -> Unit) {
  val nested = row.nested.orEmpty()
  Column(Modifier.fillMaxWidth().clickable(onClick = onToggle)) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(row.key, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
          if (row.list) pluralStringResource(R.plurals.talos_spec_items, row.size, row.size) else pluralStringResource(R.plurals.talos_spec_fields, row.size, row.size),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.primary,
        )
      }
      Text(stringResource(if (open) R.string.object_hide else R.string.object_show), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
      CopyButton(row.key, sensitive = sensitive) { nested }
    }
    if (open) {
      Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, modifier = Modifier.fillMaxWidth().padding(end = 12.dp, bottom = 8.dp)) {
        Selectable(Modifier.padding(8.dp)) { Text(highlightedYaml(nested), fontFamily = Mono, style = MaterialTheme.typography.bodySmall) }
      }
    }
  }
}
