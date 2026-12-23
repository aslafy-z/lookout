package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.CreateForm
import casa.nerds.lookout.kube.FormFields
import casa.nerds.lookout.kube.KindSchema
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.SchemaEntry
import casa.nerds.lookout.kube.SchemaSkeleton
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.FilterField
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.OutlinedButton
import casa.nerds.lookout.ui.components.PaneDialog
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.UnderLock
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * What was typed in the form of a new object, by [CreateForm.Field.id], and the fields [added]
 * to it; [asked] once Review was tapped, from when what is missing shows.
 */
@Stable
internal class CreateFormState(typed: Map<String, String> = emptyMap(), asked: Boolean = false, added: List<CreateForm.Field> = emptyList()) {
  var added by mutableStateOf(added)
    private set

  private val values = mutableStateMapOf<String, String>().apply { putAll(typed) }
  val typed: Map<String, String> get() = values.toMap()
  var asked by mutableStateOf(asked)

  operator fun get(field: CreateForm.Field): String = values[field.id].orEmpty()

  operator fun set(field: CreateForm.Field, text: String) {
    values[field.id] = text
  }

  val untouched: Boolean get() = added.isEmpty() && values.values.all { it.isBlank() }

  fun add(fields: List<CreateForm.Field>) {
    added = added + fields
  }

  /** Takes away all that came with [group], and what was typed in it. */
  fun remove(group: CreateForm.Group) {
    val (gone, kept) = added.partition { it.group?.id == group.id }
    gone.forEach { values.remove(it.id) }
    added = kept
  }

  /** What to say under [field]: a wrong text at once, an empty one only once the person asked for the review. */
  fun problem(field: CreateForm.Field): CreateForm.Problem? = CreateForm.problem(field, added, values)?.takeIf { asked || it != CreateForm.Problem.EMPTY }

  companion object {
    val Saver: Saver<CreateFormState, Any> =
      listSaver(
        save = { s -> listOf(s.asked.toString(), Json.encodeToString(s.added)) + s.typed.flatMap { listOf(it.key, it.value) } },
        restore = { l -> CreateFormState(l.drop(2).chunked(2).associate { it[0] to it[1] }, l[0].toBoolean(), Json.decodeFromString(l[1])) },
      )
  }
}

/**
 * The form of a new object of [type] over the full screen: each of [fields] under its name in
 * the manifest, with its type and its default; a tap on the name opens what the schema says of
 * it. [onYaml] goes on in the YAML editor with what was typed. Review stays on and, while a
 * value is missing or wrong, shows which and puts the cursor on the first. Leaving with
 * something typed asks first. With the [schema] of the kind, any other of its fields is added
 * over [body], the skeleton: by a shortcut, or by its name in [AddFieldSheet].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CreateFormWindow(type: ResourceType, place: String, fields: List<CreateForm.Field>, state: CreateFormState, onYaml: () -> Unit, onReview: () -> Unit, onClose: () -> Unit, body: SchemaSkeleton.Node.Fields = NO_FIELDS, schema: KindSchema? = null) {
  var leaving by remember { mutableStateOf(false) }
  var describing by remember { mutableStateOf<CreateForm.Field?>(null) }
  val close = { if (state.untouched) onClose() else leaving = true }
  val groups = state.added.groupBy { it.group }.mapNotNull { (group, held) -> group?.let { it to held } }
  // What comes as one field stands on its own; the rest is a section by what it is (`env`, `ports`).
  val (alone, together) = groups.partition { (_, held) -> held.size == 1 }
  val sections = together.groupBy { (group, _) -> group.title }
  val (optional, required) = fields.partition { it.optional }
  val shown = required + optional + alone.flatMap { it.second } + sections.values.flatten().flatMap { it.second }
  val requesters = remember { mutableMapOf<String, FocusRequester>() }
  val focus = { f: CreateForm.Field -> requesters.getOrPut(f.id) { FocusRequester() } }
  val folded = remember { mutableStateListOf<String>() }
  var added by remember { mutableStateOf<CreateForm.Field?>(null) }
  // The list or object to add to: its path in the object, empty for the whole object.
  var picking by remember { mutableStateOf<List<String>?>(null) }
  val add = { new: List<CreateForm.Field> ->
    state.add(new)
    new.firstOrNull()?.let {
      folded.remove(it.group?.title)
      added = it
    }
    Unit
  }
  val half = editorHalf()
  val review = {
    state.asked = true
    val wrong = shown.firstOrNull { state.problem(it) != null }
    if (wrong == null) onReview()
    else {
      folded.remove(wrong.group?.title)
      added = wrong
    }
  }
  UnderLock {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
      EditorFrame(half, onOutside = close) {
        Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
          IconButton(onClick = close) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.create_form_close)) }
          Column(Modifier.weight(1f)) {
            Text(type.kind, style = MaterialTheme.typography.titleMedium)
            val api = listOf(type.group, type.version).filter { it.isNotEmpty() }.joinToString("/")
            Selectable { Text("$api · $place", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
          }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          required.forEach { f -> FormField(f, state, focus(f), last = f == shown.last(), onDescribe = { describing = f }) }
          if (optional.isNotEmpty()) Text(stringResource(R.string.create_form_optional), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
          optional.forEach { f -> FormField(f, state, focus(f), last = f == shown.last(), onDescribe = { describing = f }) }
          alone.forEach { (group, held) -> held.forEach { f -> key(f.id) { FormField(f, state, focus(f), last = f == shown.last(), onDescribe = { describing = f }, onRemove = { state.remove(group) }) } } }
          sections.forEach { (title, items) ->
            key(title) {
              val open = title !in folded
              ListRow(onClick = { if (open) folded += title else folded -= title }, modifier = Modifier.bleed(), edge = BLEED, trailing = { FoldChevron(open) }) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  Text(title, fontFamily = Mono, style = MaterialTheme.typography.titleSmall)
                  if (items.size > 1) Text("${items.size}", fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
              }
              if (open) {
                items.forEach { (group, held) ->
                  key(group.id) { FormGroup(group, held, state, focus, shown.last(), onDescribe = { describing = it }, onMore = group.root?.takeIf { schema != null }?.let { { picking = it } }) }
                }
              }
            }
          }
          if (schema != null) {
            val shortcuts = remember(type, schema, fields, state.added) { FormFields.shortcuts(type, schema, fields + state.added) }
            SectionTitle(stringResource(R.string.create_form_add))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              shortcuts.forEach { s ->
                AssistChip(onClick = { add(FormFields.add(type, schema, body, fields + state.added, s)) }, label = { Text(s.label, fontFamily = Mono) }, modifier = Modifier.heightIn(min = 48.dp))
              }
            }
            OutlinedButton(onClick = { picking = emptyList() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
              Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(20.dp))
              Text(stringResource(R.string.create_form_any))
            }
          }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
          OutlinedButton(onClick = onYaml, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.create_form_yaml)) }
          Button(onClick = review, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yaml_review)) }
        }
      }
      LaunchedEffect(Unit) { if (state.untouched) { val _ = runCatching { focus(fields.first()).requestFocus() } } }
      LaunchedEffect(added) {
        added?.let { val _ = runCatching { focus(it).requestFocus() } }
        added = null
      }
      val under = picking
      if (under != null && schema != null) {
        AddFieldSheet(schema, under, remember(under, fields, state.added) { FormFields.held(schema, body, fields + state.added, under.takeIf { it.isNotEmpty() }) }, onPick = { entry ->
          picking = null
          add(FormFields.add(schema, body, fields + state.added, entry, under.takeIf { it.isNotEmpty() }))
        }, onDismiss = { picking = null })
      }
      describing?.let { f -> FieldSheet(f.keys, ExplainKey(type.kind, type.group.takeIf { it.isNotEmpty() }, type.version), onDismiss = { describing = null }) }
      if (leaving) {
        PaneDialog(
          onDismissRequest = { leaving = false },
          title = { Text(stringResource(R.string.create_form_leave)) },
          confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.yaml_leave_discard)) } },
          dismissButton = { TextButton(onClick = { leaving = false }) { Text(stringResource(R.string.yaml_leave_stay)) } },
        )
      }
    }
  }
}

/** What was added at once, on a card: two fields side by side (`name` and `value`) while the text is not enlarged; [onMore] adds another field of the same item. */
@Composable
private fun FormGroup(group: CreateForm.Group, fields: List<CreateForm.Field>, state: CreateFormState, focus: (CreateForm.Field) -> FocusRequester, last: CreateForm.Field, onDescribe: (CreateForm.Field) -> Unit, onMore: (() -> Unit)?) {
  Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, Corners.inset).padding(start = 12.dp, end = 12.dp, bottom = 4.dp)) {
    val beside = LocalDensity.current.fontScale <= BESIDE_MOST
    fields.chunked(if (beside) 2 else 1).forEach { line ->
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        line.forEach { f -> FormField(f, state, focus(f), last = f == last, onDescribe = { onDescribe(f) }, modifier = Modifier.weight(1f), narrow = line.size > 1) }
      }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      TextButton(onClick = { state.remove(group) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.create_form_remove)) }
      if (onMore != null) TextButton(onClick = onMore, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.create_form_more)) }
    }
  }
}

/** The fields of [schema] by name but those [held], those of the item at [under] when it is one; a tap adds the field to the form. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddFieldSheet(schema: KindSchema, under: List<String>, held: Set<String>, onPick: (SchemaEntry) -> Unit, onDismiss: () -> Unit) {
  var query by rememberSaveable { mutableStateOf("") }
  val root = remember(under) { under.takeIf { it.isNotEmpty() }?.let(FormFields::schemaPath) }
  val found by produceState<List<SchemaEntry>?>(null, schema, root, query) { value = withContext(Dispatchers.Default) { FormFields.search(schema, query, root, held) } }
  Sheet(onDismissRequest = onDismiss, sheetState = rememberSheetState()) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
      FilterField(query, stringResource(R.string.create_form_search)) { query = it }
      val entries = found.orEmpty()
      if (found?.isEmpty() == true) EmptyNote(stringResource(R.string.create_form_none))
      LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        items(entries, key = { it.path }) { e ->
          ListRow(onClick = { onPick(e) }, modifier = Modifier.bleed(), edge = BLEED) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
              Text(e.name, fontFamily = Mono, style = MaterialTheme.typography.titleSmall)
              Text(e.type, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val parent = e.path.substringBeforeLast('.', "").removePrefix(root.orEmpty()).trimStart('.', '[', ']')
            if (parent.isNotEmpty()) Text(parent, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.StartEllipsis)
          }
        }
      }
    }
  }
}

private val NO_FIELDS = SchemaSkeleton.Node.Fields(emptyList())

/** The font scale up to which two fields fit side by side on a phone. */
private const val BESIDE_MOST = 1.3f

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormField(field: CreateForm.Field, state: CreateFormState, focus: FocusRequester, last: Boolean, onDescribe: () -> Unit, modifier: Modifier = Modifier, narrow: Boolean = false, onRemove: (() -> Unit)? = null) {
  val problem =
    when (state.problem(field)) {
      CreateForm.Problem.EMPTY -> stringResource(R.string.create_form_empty)
      CreateForm.Problem.TWICE -> stringResource(R.string.create_form_twice)
      CreateForm.Problem.NOT_A_NUMBER -> stringResource(R.string.create_form_number)
      null -> null
    }
  val focusManager = LocalFocusManager.current
  Column(modifier) {
    Row(
      Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.field_describe), onClick = onDescribe).heightIn(min = 48.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(field.label, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, maxLines = if (narrow) 1 else Int.MAX_VALUE, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f))
      if (!narrow) Text(field.type.word + field.default?.let { " = $it" }.orEmpty(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      onRemove?.let { IconButton(onClick = it) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.create_form_remove_what, field.label), modifier = Modifier.size(20.dp)) } }
    }
    val choices = if (field.type == ValueType.BOOLEAN) listOf("true", "false") else field.choices
    val told = if (problem != null) Modifier.semantics { error(problem) } else Modifier
    if (choices.isNotEmpty()) {
      FlowRow(told.focusRequester(focus), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { c -> FilterChip(selected = state[field] == c, onClick = { state[field] = c }, label = { Text(c, fontFamily = Mono) }, modifier = Modifier.heightIn(min = 48.dp)) }
      }
    } else {
      InsetField(
        state[field],
        { state[field] = it },
        modifier = told.focusRequester(focus),
        label = field.label,
        keyboardOptions =
          KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = if (field.type == ValueType.INTEGER) KeyboardType.Number else KeyboardType.Ascii,
            imeAction = if (last) ImeAction.Done else ImeAction.Next,
          ),
        onDone = { if (last) focusManager.clearFocus() else { val _ = focusManager.moveFocus(FocusDirection.Next) } },
      )
    }
    problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp)) }
  }
}
