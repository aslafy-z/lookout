package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.CreateForm
import casa.nerds.lookout.kube.CreateForm.Problem.What
import casa.nerds.lookout.kube.EditForm
import casa.nerds.lookout.kube.FormChecks
import casa.nerds.lookout.kube.FormCustoms
import casa.nerds.lookout.kube.FormDraft
import casa.nerds.lookout.kube.FormFields
import casa.nerds.lookout.kube.FormNames
import casa.nerds.lookout.kube.FormWords
import casa.nerds.lookout.kube.KindSchema
import casa.nerds.lookout.kube.Offer
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.SchemaEntry
import casa.nerds.lookout.kube.SchemaSkeleton
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.EmptyNote
import casa.nerds.lookout.ui.components.FilterField
import casa.nerds.lookout.ui.components.saidOf
import casa.nerds.lookout.ui.components.FoldChevron
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.ListRow
import casa.nerds.lookout.ui.components.OutlinedButton
import casa.nerds.lookout.ui.components.PaneDialog
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.SecureWindow
import casa.nerds.lookout.ui.components.SensitiveCopies
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.Sheet
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.UnderLock
import casa.nerds.lookout.ui.components.rememberSheetState
import casa.nerds.lookout.ui.components.readableWidth
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * What was typed in the form of a new object, by [CreateForm.Field.id], and the fields [added]
 * to it; [asked] once Review was tapped, from when what is missing shows. [from] is the object
 * being edited, null for a new one.
 */
@Stable
internal class CreateFormState(typed: Map<String, String> = emptyMap(), asked: Boolean = false, added: List<CreateForm.Field> = emptyList(), from: EditForm.Start? = null) {
  var added by mutableStateOf(added)
    private set

  var from by mutableStateOf(from)
    private set

  private val values = mutableStateMapOf<String, String>().apply { putAll(typed) }
  val typed: Map<String, String> get() = values.toMap()
  var asked by mutableStateOf(asked)

  operator fun get(field: CreateForm.Field): String = text(field.id)

  /** What was typed in the field of this [CreateForm.Field.id], shown or not. */
  fun text(id: String): String = values[id].orEmpty()

  operator fun set(field: CreateForm.Field, text: String) {
    values[field.id] = text
  }

  val untouched: Boolean
    get() = from?.let { start -> added.map { it.id } == start.added.map { it.id } && start.all.none(::changed) } ?: (added.isEmpty() && values.values.all { it.isBlank() })

  /** Whether [field] holds something else than the object being edited. */
  fun changed(field: CreateForm.Field): Boolean = from?.typed?.get(field.id) != this[field]

  /** Goes on from [live], the object as the cluster has it now, when nothing typed is about what changed in it. */
  fun follow(live: EditForm.Start) {
    val start = from ?: return
    if (untouched) restart(live) else if (start.fits(live) && start.all.none { changed(it) && start.typed[it.id] != live.typed[it.id] }) keep(live)
  }

  /** The same with what was typed kept over what [live] holds. */
  fun keep(live: EditForm.Start) {
    live.all.filterNot(::changed).forEach { values[it.id] = live.typed.getValue(it.id) }
    from = live
  }

  fun restart(live: EditForm.Start) {
    values.clear()
    values.putAll(live.typed)
    added = live.added
    asked = false
    from = live
  }

  fun add(fields: List<CreateForm.Field>) {
    added = added + fields
  }

  /** Puts [offer], one of [offered], in [field], after what a list holds, and what goes with it in the fields beside it, added to the [shown] ones when missing. */
  fun pick(field: CreateForm.Field, offer: Offer, offered: List<Offer>, shown: List<CreateForm.Field>) {
    val put = if (field.type == ValueType.LIST) FormWords.added(offer, offered, this[field]) { key -> text((field.path.dropLast(1) + key).joinToString(".")) } else offer
    val (texts, new) = FormNames.picked(field, put, shown)
    if (new.isNotEmpty()) add(new)
    values.putAll(texts)
  }

  /** Takes away all that came with [group], the items inside it too, and what was typed in them. */
  fun remove(group: CreateForm.Group) {
    val (gone, kept) = added.partition { f -> f.group?.id.orEmpty().let { it == group.id || it.startsWith(group.id + ".") } }
    gone.forEach { values.remove(it.id) }
    added = kept
  }

  /** What to say under [field]: a wrong text at once, an empty one only once the person asked for the review. */
  fun problem(field: CreateForm.Field): CreateForm.Problem? = CreateForm.problem(field, added, values)?.takeIf { asked || it != CreateForm.Problem.EMPTY }

  companion object {
    fun of(start: EditForm.Start) = CreateFormState(start.typed, added = start.added, from = start)

    /** Keeps what differs from [start]; an object that changed since it was saved opens as it is now. */
    fun saver(start: EditForm.Start): Saver<CreateFormState, Any> =
      listSaver(
        save = { s ->
          val base = s.from ?: start
          val had = base.all.associateBy { it.id }
          val kept = s.added.mapTo(mutableSetOf()) { it.id }
          listOf(base.obj.hashCode().toString(), s.asked.toString(), Json.encodeToString(s.added.filter { it.id !in had }), Json.encodeToString(base.added.map { it.id }.filter { it !in kept })) +
            s.typed.filter { (id, text) -> base.typed[id] != text }.flatMap { listOf(it.key, it.value) }
        },
        restore = { l ->
          if (l[0] != start.obj.hashCode().toString()) of(start)
          else {
            val gone = Json.decodeFromString<List<String>>(l[3]).toSet()
            CreateFormState(start.typed - gone + l.drop(4).chunked(2).associate { it[0] to it[1] }, l[1].toBoolean(), start.added.filter { it.id !in gone } + Json.decodeFromString<List<CreateForm.Field>>(l[2]), start)
          }
        },
      )

    val Saver: Saver<CreateFormState, Any> =
      listSaver(
        save = { s -> listOf(s.asked.toString(), Json.encodeToString(s.added)) + s.typed.flatMap { listOf(it.key, it.value) } },
        restore = { l -> CreateFormState(l.drop(2).chunked(2).associate { it[0] to it[1] }, l[0].toBoolean(), Json.decodeFromString(l[1])) },
      )
  }
}

/**
 * The form of a new object of [type] over the full screen: each of [fields] under its name in
 * the manifest, empty with its default or its type in gray; a tap on the name opens what the
 * schema says of it. What is typed is checked against the [schema] ([FormChecks]). A field that
 * names an object of the cluster takes one of its [offers] too. [onYaml] goes on in the YAML editor with what was typed. Review stays on and, while a
 * value is missing or wrong, shows which and puts the cursor on the first. Leaving with
 * something typed asks first. With the [schema] of the kind, any other of its fields is added
 * over [body], the skeleton: by a shortcut, or by its name in [AddFieldSheet].
 *
 * On an object being edited ([CreateFormState.from]) only what was changed is checked, and
 * Review waits for a change; [notice] stands over the buttons and holds Review back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CreateFormWindow(type: ResourceType, place: String, fields: List<CreateForm.Field>, state: CreateFormState, onYaml: () -> Unit, onReview: () -> Unit, onClose: () -> Unit, body: SchemaSkeleton.Node.Fields = NO_FIELDS, schema: KindSchema? = null, offers: @Composable (CreateForm.Field) -> List<Offer> = { emptyList() }, notice: (@Composable () -> Unit)? = null) {
  var leaving by remember { mutableStateOf(false) }
  var describing by remember { mutableStateOf<CreateForm.Field?>(null) }
  val close = { if (state.untouched) onClose() else leaving = true }
  val groups = state.added.groupBy { it.group }.mapNotNull { (group, held) -> group?.let { it to held } }
  // What is added as one field stands on its own; the rest is a section by what it is (`env`, `ports`).
  val had = remember(state.from) { state.from?.added.orEmpty().mapTo(mutableSetOf()) { it.group?.id } }
  val (alone, together) = groups.partition { (group, held) -> held.size == 1 && group.id !in had }
  val sections = together.groupBy { (group, _) -> group.title }
  val order = remember(fields, state.added) { CreateForm.ordered(fields, alone.flatMap { it.second }) }
  // An object that exists has many fields: each stands under what holds it in the manifest.
  val parts = remember(fields, state.added, state.from) { if (state.from == null) null else EditForm.parts(fields + alone.flatMap { it.second }) }
  val shown = (parts?.flatMap { it.fields } ?: (order.first + order.rest)) + sections.values.flatten().flatMap { it.second }
  val spots = remember { mutableMapOf<String, Spot>() }
  val described = remember(schema) { mutableMapOf<String, SchemaEntry?>() }
  val form =
    FormParts(
      state,
      check = { f -> if (state.from != null && !state.changed(f)) null else state.problem(f) ?: FormChecks.problem(type, f, state[f], schema?.let { described.getOrPut(f.id) { FormFields.entryOf(it, f) } })?.takeIf { it != CreateForm.Problem.EMPTY } },
      spot = { f -> spots.getOrPut(f.id) { Spot() } },
      offers = offers,
      shown = shown,
      // The names of objects are long, and so are some values an object holds already.
      whole = { f -> wide(f) || FormNames.of(type, f).isNotEmpty() || f.label.length > HALF_MOST || state.from?.typed?.get(f.id).orEmpty().length > HALF_MOST },
      last = shown.lastOrNull(),
      onDescribe = { describing = it },
    )
  val folded = remember { mutableStateListOf<String>().apply { addAll(state.from?.folded.orEmpty()) } }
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
  val draft = remember(type, schema, body, fields, state.added, state.from) { schema?.let { FormDraft(type, it, body, fields + state.added, state.from?.added.orEmpty(), state.from?.once.orEmpty()) } }
  val half = editorHalf()
  val review = {
    state.asked = true
    val wrong = shown.firstOrNull { form.check(it) != null }
    if (wrong == null) onReview()
    else {
      folded.remove(wrong.group?.title)
      added = wrong
    }
  }
  UnderLock {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
      SecureWindow(CreateForm.secret(type))
      SensitiveCopies(CreateForm.secret(type)) {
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
          Column(Modifier.weight(1f).readableWidth().fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val draw: @Composable (CreateForm.Field, Boolean) -> Unit = { f, completes -> key(f.id) { form.FormField(f, small = f.optional && (parts == null || f.label.length <= INLINE_MOST), completes = completes, onRemove = f.group?.let { group -> { state.remove(group) } }) } }
            parts?.forEach { part ->
              part.under?.let { Text(it, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp).semantics { heading() }) }
              part.fields.forEach { draw(it, false) }
            }
            if (parts == null) CreateForm.runs(order.first).forEach { run ->
              if (run.under == null) run.fields.forEach { draw(it, true) }
              else key(run.under, run.fields.first().id) {
                Text(run.under, fontFamily = Mono, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
                Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, Corners.inset).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { run.fields.forEach { draw(it, true) } }
              }
            }
            if (parts == null && order.first.isNotEmpty() && order.rest.any { it.optional }) Text(stringResource(R.string.create_form_optional), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            if (parts == null) order.rest.forEach { draw(it, false) }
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
                  items.forEachIndexed { i, (group, held) ->
                    key(group.id) {
                      val root = group.root
                      val more = remember(schema, body, state.added, root) { schema != null && root != null && FormFields.takesMore(schema, body, fields + state.added, root) }
                      form.FormGroup(group, if (items.size > 1) "$title ${i + 1}" else title, held, onMore = if (more && root != null) ({ picking = root }) else null)
                    }
                  }
                }
              }
            }
            if (schema != null) {
              val shortcuts = remember(draft) { draft?.let(FormFields::shortcuts).orEmpty() }
              SectionTitle(stringResource(R.string.create_form_add))
              FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shortcuts.forEach { s ->
                  AssistChip(onClick = { draft?.let { add(s.add(it).map { f -> FormCustoms.fit(type, f) }) } }, label = { Text(s.label, fontFamily = Mono) }, modifier = Modifier.heightIn(min = 48.dp))
                }
              }
              OutlinedButton(onClick = { picking = emptyList() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(20.dp))
                Text(stringResource(R.string.create_form_any))
              }
            }
          }
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          notice?.invoke()
          Row(Modifier.readableWidth().fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            OutlinedButton(onClick = onYaml, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.create_form_yaml)) }
            Button(onClick = review, enabled = notice == null && (state.from == null || !state.untouched), modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yaml_review)) }
          }
        }
      }
      LaunchedEffect(Unit) { if (state.from == null && state.untouched) { val _ = runCatching { form.spot(shown.first()).focus.requestFocus() } } }
      LaunchedEffect(added) {
        added?.let {
          // A choice takes no focus on a touch screen: it is only brought in view.
          form.spot(it).view.bringIntoView()
          val _ = runCatching { form.spot(it).focus.requestFocus() }
        }
        added = null
      }
      val under = picking
      if (under != null && schema != null && draft != null) {
        AddFieldSheet(schema, under, remember(under, fields, state.added) { FormFields.held(schema, body, fields + state.added, under.takeIf { it.isNotEmpty() }) }, draft.once, onPick = { entry ->
          picking = null
          val new = FormFields.add(draft, entry, under.takeIf { it.isNotEmpty() })
          // All of it is in the form already: the cursor goes there.
          if (new.isEmpty()) added = shown.firstOrNull { FormFields.schemaPath(it.path).startsWith(entry.path) } else add(new)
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

/** Where a field is: to put the cursor in it, and to bring it in view. */
private class Spot(val focus: FocusRequester = FocusRequester(), val view: BringIntoViewRequester = BringIntoViewRequester())

/** What every field of one form is drawn with: [check] says what is wrong with it, [offers] what it may be picked from; [shown] are all of them, [last] the one the keyboard ends on. */
private class FormParts(
  val state: CreateFormState,
  val check: (CreateForm.Field) -> CreateForm.Problem?,
  val spot: (CreateForm.Field) -> Spot,
  val offers: @Composable (CreateForm.Field) -> List<Offer>,
  val shown: List<CreateForm.Field>,
  /** Whether a field takes a whole line of its card. */
  val whole: (CreateForm.Field) -> Boolean,
  val last: CreateForm.Field?,
  val onDescribe: (CreateForm.Field) -> Unit,
)

/** What was added at once, on a card: two short fields side by side (`name` and `value`) while the text is not enlarged; [onMore] adds another field of the same item. */
@Composable
private fun FormParts.FormGroup(group: CreateForm.Group, name: String, fields: List<CreateForm.Field>, onMore: (() -> Unit)?) {
  Column(Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outlineVariant, Corners.inset).padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)) {
    val beside = LocalDensity.current.fontScale <= BESIDE_MOST
    val lines = mutableListOf<List<CreateForm.Field>>()
    for (f in fields) {
      val before = lines.lastOrNull()?.singleOrNull()
      if (beside && before != null && !whole(before) && !whole(f)) lines[lines.lastIndex] = listOf(before, f) else lines += listOf(f)
    }
    lines.forEach { line ->
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { line.forEach { f -> FormField(f, modifier = Modifier.weight(1f), narrow = line.size > 1) } }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      val remove = stringResource(R.string.create_form_remove)
      TextButton(onClick = { state.remove(group) }, modifier = Modifier.heightIn(min = 48.dp).saidOf(remove, name)) { Text(remove) }
      if (onMore != null) TextButton(onClick = onMore, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.create_form_more)) }
    }
  }
}

/** The fields of [schema] by name but those [held] and those set [once], those of the item at [under] when it is one; a tap adds the field to the form. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddFieldSheet(schema: KindSchema, under: List<String>, held: Set<String>, once: Set<String>, onPick: (SchemaEntry) -> Unit, onDismiss: () -> Unit) {
  var query by rememberSaveable { mutableStateOf("") }
  val root = remember(under) { under.takeIf { it.isNotEmpty() }?.let(FormFields::schemaPath) }
  val found by produceState<List<SchemaEntry>?>(null, schema, root, query) { value = withContext(Dispatchers.Default) { FormFields.search(schema, query, root, held, once) } }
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

/** How many objects a menu lists at once: past it, typing narrows them. */
private const val OFFERED_MOST = 50

/** The characters half a line of a card shows. */
private const val HALF_MOST = 16

/** The characters of a name shown whole beside its control. */
private const val INLINE_MOST = 20

/** The width of a name beside its control, for one of the control. */
private const val INLINE_NAME = 0.7f

/** The font scale up to which two fields fit side by side on a phone. */
private const val BESIDE_MOST = 1.3f

/** Whether [field] takes a whole line: a text of several lines, or a list. */
private fun wide(field: CreateForm.Field) = field.long || field.type == ValueType.YAML || field.type == ValueType.LIST

/**
 * One field: its name, over the control its type asks for. Two or three short choices are
 * connected buttons, more of them a menu; the rest is typed. A text is told wrong once the
 * typing pauses, and right at once. A [small] one, which can be left alone, has its name beside
 * the control, on one line: only the end of it (`.namespace`) when it [completes] the field above.
 */
@Composable
private fun FormParts.FormField(field: CreateForm.Field, modifier: Modifier = Modifier, narrow: Boolean = false, small: Boolean = false, completes: Boolean = false, onRemove: (() -> Unit)? = null) {
  val found = check(field)
  val text = state[field]
  var told by remember { mutableStateOf(found) }
  LaunchedEffect(found, text, state.asked) {
    if (found != null && !state.asked) delay(TOLD_AFTER_MS)
    told = found
  }
  val problem = told?.takeIf { found != null }?.let { said(it) }
  val spot = spot(field)
  val control = (if (problem != null) Modifier.semantics { error(problem) } else Modifier).focusRequester(spot.focus)
  val choices = if (field.type == ValueType.BOOLEAN) BOOLEANS else field.choices
  val offerable = !field.long && (field.type == ValueType.TEXT || field.type == ValueType.INTEGER || field.type == ValueType.LIST)
  val inline = small && !wide(field) && LocalDensity.current.fontScale <= BESIDE_MOST
  val name: @Composable (Modifier) -> Unit = { m ->
    Text(
      if (inline && completes && '.' in field.label) "." + field.label.substringAfterLast('.') else field.label,
      fontFamily = Mono,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = if (narrow || inline) 1 else Int.MAX_VALUE,
      overflow = TextOverflow.StartEllipsis,
      modifier = m.clickable(onClickLabel = stringResource(R.string.field_describe)) { onDescribe(field) }.padding(vertical = if (inline) 12.dp else 4.dp),
    )
  }
  Column(modifier.bringIntoViewRequester(spot.view)) {
    if (!inline) name(Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      if (inline) name(Modifier.weight(INLINE_NAME))
      Box(Modifier.weight(1f)) {
        when {
          choices.isNotEmpty() -> ChoiceControl(field, choices, control)
          offerable -> OfferedInput(field, offers(field), control)
          else -> TextInput(field, control)
        }
      }
      onRemove?.let { IconButton(onClick = it) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.create_form_remove_what, field.label), modifier = Modifier.size(20.dp)) } }
    }
    problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp)) }
  }
}

@Composable
private fun FormParts.TextInput(field: CreateForm.Field, modifier: Modifier, onType: () -> Unit = {}, trailing: (@Composable () -> Unit)? = null) {
  val focusManager = LocalFocusManager.current
  val several = field.long || field.type == ValueType.YAML
  val ends = field == last
  InsetField(
    state[field],
    {
      if (it != state[field]) {
        state[field] = it
        onType()
      }
    },
    modifier = modifier,
    placeholder = field.sample,
    label = field.label,
    keyboardOptions =
      KeyboardOptions(
        capitalization = KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType =
          when (field.type) {
            ValueType.INTEGER -> KeyboardType.Number
            ValueType.NUMBER -> KeyboardType.Decimal
            else -> KeyboardType.Ascii
          },
        imeAction = if (several) ImeAction.Default else if (ends) ImeAction.Done else ImeAction.Next,
      ),
    onDone = if (several) null else ({ if (ends) focusManager.clearFocus() else { val _ = focusManager.moveFocus(FocusDirection.Next) } }),
    compact = true,
    lines = if (several) LINES else 1,
    trailing = trailing,
  )
}

/**
 * A text typed, or picked from [offered]: the arrow lists them all, typing those that hold what
 * is typed. The menu closes once a name is picked or typed whole, and as the cursor leaves: a
 * tap meant for a field under it never picks another. A list takes several, and keeps it open.
 * With nothing to pick it is a plain field, the same one once the names are read: the cursor
 * stays in it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FormParts.OfferedInput(field: CreateForm.Field, offered: List<Offer>, modifier: Modifier) {
  var open by remember { mutableStateOf(false) }
  var typing by remember { mutableStateOf(false) }
  val typed = state[field].trim()
  val several = field.type == ValueType.LIST
  val matching = (if (several) FormWords.matching(offered, typed) else if (typing) FormNames.matching(offered, typed) else offered).take(OFFERED_MOST)
  ExposedDropdownMenuBox(
    expanded = open,
    onExpandedChange = {
      open = it
      typing = false
    },
  ) {
    val picks = offered.isNotEmpty()
    val type = {
      open = picks
      typing = true
    }
    val arrow: @Composable () -> Unit = { Box(Modifier.size(40.dp).menuAnchor(ExposedDropdownMenuAnchorType.SecondaryEditable), contentAlignment = Alignment.Center) { MenuArrow() } }
    TextInput(field, modifier.onFocusChanged { if (!it.isFocused) open = false }.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable, enabled = picks), onType = type, trailing = arrow.takeIf { picks })
    ExposedDropdownMenu(expanded = open && matching.isNotEmpty(), onDismissRequest = { open = false }) {
      matching.forEach { o ->
        Choice(o.text, picked = o.text == typed && o.sets.all { (key, value) -> state.typed[(field.path.dropLast(1) + key).joinToString(".")].orEmpty() == value }, about = o.about) {
          state.pick(field, o, offered, shown)
          open = several
        }
      }
    }
  }
}

/** One of [choices], the default marked by its gray fill; an optional one is left out again by a second tap. */
@Composable
private fun FormParts.ChoiceControl(field: CreateForm.Field, choices: List<String>, modifier: Modifier) {
  val picked = state[field]
  val pick = { c: String -> state[field] = if (c == picked && field.optional) "" else c }
  BoxWithConstraints(modifier.fillMaxWidth()) {
    val each = choices.maxOf { it.length } * LETTER_DP * LocalDensity.current.fontScale + SEGMENT_PADDING_DP
    if (choices.size <= SEGMENTS && each * choices.size <= maxWidth.value) {
      // As high as the boxes beside it: a tap near its edges still counts.
      CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 40.dp) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
          choices.forEachIndexed { i, c ->
            val default = c == field.default
            val word = stringResource(R.string.create_form_default)
            SegmentedButton(
              selected = picked == c,
              onClick = { pick(c) },
              shape = SegmentedButtonDefaults.itemShape(i, choices.size, Corners.inset),
              // Its state stays Compose's own, which says whether it is picked.
              modifier = Modifier.semantics { contentDescription = listOfNotNull(field.label, c, word.takeIf { default }).joinToString(" ") },
              colors = SegmentedButtonDefaults.colors(inactiveContainerColor = if (default && picked.isEmpty()) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface),
              icon = {},
            ) {
              Text(c, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
            }
          }
        }
      }
    } else {
      var open by remember { mutableStateOf(false) }
      val empty = picked.isEmpty()
      val value = if (empty) field.default ?: field.type.word else picked
      Row(
        Modifier.fillMaxWidth().clip(Corners.inset).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable(role = Role.DropdownList) { open = true }.heightIn(min = 40.dp).padding(start = 12.dp).semantics {
          contentDescription = field.label
          stateDescription = value
        },
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(value, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, color = if (empty) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { MenuArrow() }
      }
      DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        choices.forEach { c ->
          Choice(c, picked = c == picked) {
            pick(c)
            open = false
          }
        }
      }
    }
  }
}

@Composable
private fun MenuArrow() = Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp).rotate(90f))

@Composable
private fun Choice(text: String, picked: Boolean, about: String = "", onClick: () -> Unit) =
  DropdownMenuItem(
    text = {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontFamily = Mono, modifier = Modifier.weight(1f, fill = false))
        if (about.isNotEmpty()) Text(about, fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    },
    onClick = onClick,
    trailingIcon = if (picked) { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.logs_choice_selected), modifier = Modifier.size(20.dp)) } } else null,
  )

@Composable
private fun said(problem: CreateForm.Problem): String =
  when (problem.what) {
    What.EMPTY -> stringResource(R.string.create_form_empty)
    What.TWICE -> stringResource(R.string.create_form_twice)
    What.NOT_A_NUMBER -> stringResource(R.string.create_form_number)
    What.NOT_YAML -> stringResource(R.string.create_form_not_yaml)
    What.RANGE -> stringResource(R.string.create_form_range, problem.detail)
    What.LENGTH -> stringResource(R.string.create_form_length, problem.detail)
    What.PATTERN -> stringResource(R.string.create_form_pattern, problem.detail)
    What.FORMAT -> stringResource(R.string.create_form_format, problem.detail)
    What.QUANTITY -> stringResource(R.string.create_form_quantity)
    What.NAME -> stringResource(R.string.create_form_name)
    What.SHORT_NAME -> stringResource(R.string.create_form_short_name)
    What.LABEL -> stringResource(R.string.create_form_label)
    What.SPACE -> stringResource(R.string.create_form_space)
    What.EITHER -> stringResource(R.string.create_form_either)
  }

private val BOOLEANS = listOf("true", "false")

/** Up to how many choices are buttons side by side, and the width of a letter and of the padding of one. */
private const val SEGMENTS = 3
private const val LETTER_DP = 7.4f
private const val SEGMENT_PADDING_DP = 26f

/** The lines a text of several starts with. */
private const val LINES = 3

/** How long the typing pauses before a text is told wrong. */
private const val TOLD_AFTER_MS = 600L
