package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Priority
import casa.nerds.lookout.kube.KindSchema
import casa.nerds.lookout.kube.KindSchemas
import casa.nerds.lookout.kube.YamlPath
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.components.Reading
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.collectOnPage
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.machines.rememberClusterData
import casa.nerds.lookout.ui.theme.Mono

/**
 * What the schema says of a field, in a sheet: the field [keys] lead to ([YamlPath.at] of a line)
 * in the schema of the kind [named] ([describedKind] of the text), read as the page that explains
 * the kind reads it, so a schema read once opens here offline too. [onExplain], when given, opens
 * that page at the field.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FieldSheet(keys: List<String>, named: ExplainKey?, onDismiss: () -> Unit, onExplain: ((ExplainKey) -> Unit)? = null) {
  val data = rememberClusterData()
  var asked by remember { mutableIntStateOf(0) }
  val found by produceState<Explained?>(null, data, named, asked) { value = if (data != null && named != null) Explained.of(data, named) else null }
  val f = found
  val version = named?.version?.takeIf { f != null && it in f.versions }
  val read = remember(data, f, version) { if (f?.kind != null && version != null) data?.kindSchema(f.group, version, f.kind, f.plural) else null }
  val loaded: Loaded<KindSchema?> = read?.collectOnPage()?.value ?: Loaded()
  val schema = loaded.value
  val entry = remember(schema, keys) { schema?.let { KindSchemas.at(it, keys) } }
  Sheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      val error = loaded.error
      when {
        entry != null -> {
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            Text(entry.name, fontFamily = Mono, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Text(entry.type, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.required) Text(stringResource(R.string.schema_required), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
          }
          FieldDetails(entry)
          if (onExplain != null && named != null) {
            TextButton(onClick = { onExplain(named.copy(version = version, field = entry.path)) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.explain_open)) }
          }
        }
        keys.isEmpty() -> EmptyNote(stringResource(R.string.field_at_root))
        named == null -> EmptyNote(stringResource(R.string.field_no_kind))
        data == null -> EmptyNote(stringResource(R.string.load_no_cluster))
        f == null -> Reading(stringResource(R.string.explain_reading, named.kind))
        f.kind == null && f.failed != null -> ReadFailed(f.failed, onRetry = { asked++ })
        f.kind == null -> EmptyNote(stringResource(R.string.instances_unknown_kind, named.kind))
        read == null -> EmptyNote(stringResource(R.string.explain_not_described, named.kind, named.version.orEmpty()))
        schema == null && error != null -> ReadFailed(error, onRetry = { read.refresh(Priority.USER) })
        schema == null && loaded.fetchedAt == 0L -> Reading(stringResource(R.string.explain_reading, named.kind))
        else -> EmptyNote(stringResource(R.string.field_not_described, keys.joinToString("."), named.kind))
      }
    }
  }
}

/**
 * The kind a YAML [text] names at its root, by its `apiVersion` and `kind`, for the page that
 * explains it; null when either is missing.
 */
internal fun describedKind(text: String): ExplainKey? {
  val kind = YamlPath.root(text, "kind") ?: return null
  val api = YamlPath.root(text, "apiVersion") ?: return null
  return ExplainKey(kind, api.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }, api.substringAfterLast('/'))
}

/**
 * The schema of the kind [named], read as the page that explains it reads it (a schema read
 * once is kept on the device); null while it reads, or when nothing describes the kind.
 */
@Composable
internal fun rememberKindSchema(named: ExplainKey?): KindSchema? {
  val data = rememberClusterData()
  val found by produceState<Explained?>(null, data, named) { value = if (data != null && named != null) Explained.of(data, named) else null }
  val f = found
  val version = named?.version?.takeIf { f != null && it in f.versions }
  val read = remember(data, f, version) { if (f?.kind != null && version != null) data?.kindSchema(f.group, version, f.kind, f.plural) else null }
  return read?.collectOnPage()?.value?.value
}
