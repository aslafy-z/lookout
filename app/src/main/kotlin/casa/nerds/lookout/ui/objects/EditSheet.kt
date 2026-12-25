package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.page.MASK
import casa.nerds.lookout.ui.components.AnswerError
import casa.nerds.lookout.ui.components.Caution
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import casa.nerds.lookout.ui.components.SecureWindow
import casa.nerds.lookout.ui.components.SensitiveCopies
import casa.nerds.lookout.ui.components.Sheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.SwitchRow
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.rememberSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ClaimGrowth
import casa.nerds.lookout.kube.ContainerResources
import casa.nerds.lookout.kube.InlineCredentials
import casa.nerds.lookout.kube.ObjectEdit
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.kube.SecretText
import casa.nerds.lookout.kube.YamlView
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.kube.SchemaField
import casa.nerds.lookout.kube.SchemaFields
import casa.nerds.lookout.ui.components.SheetTitle
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/**
 * The edits of an object: first the ones its kind takes and the whole object as YAML ([onYaml])
 * or, once its schema is read, in a form of all its fields ([onForm]), then the few fields of the one picked,
 * prefilled from the object. [schema] holds the plain fields of `spec` for the form that edits
 * one of them. [refused] says why the last way picked did not open. A value of a Secret is typed and shown as dots until Show is tapped, and is kept
 * out of what the system saves of the screen. An edit that would be refused says why under the field it is
 * about, before any request. A value somebody else changed since the form took it is told over
 * the button, which waits for the person to start over from it or keep their own. With [opensOn] it opens on that form. [onReview] gets the edit to check and confirm in [ConfirmWrite];
 * the Done key of the keyboard sends it there too.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditSheet(source: ObjectEdits.Source, schema: SchemaRead, refused: String?, onCancel: () -> Unit, onYaml: () -> Unit, onForm: (() -> Unit)? = null, opensOn: EditOpening? = null, onReview: (ObjectEdit) -> Unit) {
  var kind by rememberSaveable { mutableStateOf(opensOn?.kind) }
  val containers = remember(source.obj) { ObjectEdits.containers(source.obj) }
  var container by rememberSaveable { mutableStateOf(opensOn?.memoryOf ?: containers.firstOrNull()?.name.orEmpty()) }
  var name by rememberSaveable { mutableStateOf("") }
  val secret = remember(source.obj) { ObjectEdits.secret(source.obj) }
  // A value that may be a credential stays out of the state saved for the screen.
  val sensitive = remember(source.obj) { secret || YamlView.hides(source.obj) }
  var value by if (sensitive) remember { mutableStateOf(TextFieldValue("")) } else rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
  var revealed by remember { mutableStateOf(false) }
  // The value of [name] was cleared by the person: a value too long for a field (or compressed) is only replaced once cleared.
  var cleared by rememberSaveable(name) { mutableStateOf(false) }
  val offered = remember(source.obj, schema) { (schema as? SchemaRead.Ready)?.let { SchemaFields.offered(it.fields, source.obj, source.taken) }.orEmpty() }
  var remove by rememberSaveable { mutableStateOf(false) }
  var slot by rememberSaveable { mutableIntStateOf(0) }
  val picked = containers.firstOrNull { it.name == container }
  // The cursor goes after a value put in a field: what is changed of an image is its end, the tag.
  fun put(text: String) {
    value = TextFieldValue(text, TextRange(text.length))
  }
  // The change [form] makes with [text] in its field, or its removal without; null while no field of `spec` is picked.
  fun editOf(form: ObjectEdits.Kind, text: String?): ObjectEdit? =
    when (form) {
      ObjectEdits.Kind.DATA -> ObjectEdit.Data(name.trim(), text)
      ObjectEdits.Kind.FIELD -> offered.firstOrNull { it.name == name }?.let { ObjectEdit.Field(it, text) }
      ObjectEdits.Kind.IMAGE -> ObjectEdit.Image(container, text.orEmpty().trim())
      ObjectEdits.Kind.ENV -> ObjectEdit.Env(container, name.trim(), text)
      ObjectEdits.Kind.LABEL, ObjectEdits.Kind.ANNOTATION -> ObjectEdit.Meta(form == ObjectEdits.Kind.ANNOTATION, name.trim(), text)
      ObjectEdits.Kind.RESOURCES -> ObjectEdit.Resources(container, SLOTS[slot].resource, SLOTS[slot].limit, text?.trim())
      ObjectEdits.Kind.SIZE -> ObjectEdit.Size(text.orEmpty().trim())
    }
  fun markOf(form: ObjectEdits.Kind?): String = form?.let { editOf(it, null) }?.let { ObjectEdits.mark(source.obj, it) }.orEmpty()
  // What the object held where the form writes when the form took its value: the page goes on reading the object under it.
  val hold = if (sensitive) remember { FormHold(markOf(kind)) } else rememberSaveable(saver = FormHold.Saver) { FormHold(markOf(kind)) }
  // What the object holds now where [form] writes: what it runs is where a change of it starts.
  fun held(form: ObjectEdits.Kind): String? {
    val of = containers.firstOrNull { it.name == container }
    return when (form) {
      ObjectEdits.Kind.IMAGE -> of?.image
      ObjectEdits.Kind.SIZE -> ObjectEdits.size(source.obj)
      ObjectEdits.Kind.RESOURCES -> of?.resources?.get(SLOTS[slot].key)
      ObjectEdits.Kind.ENV -> of?.env?.firstOrNull { it.name == name.trim() }?.value
      ObjectEdits.Kind.LABEL -> ObjectEdits.labels(source.obj)[name.trim()]
      ObjectEdits.Kind.ANNOTATION -> ObjectEdits.annotations(source.obj)[name.trim()]
      ObjectEdits.Kind.DATA -> ObjectEdits.data(source.obj)[name.trim()]
      // A switch nobody set and the schema gives no default for starts off.
      ObjectEdits.Kind.FIELD -> offered.firstOrNull { it.name == name }?.let { f -> SchemaFields.value(source.obj, f) ?: f.default ?: if (f.type == SchemaField.Type.BOOLEAN) "false" else null }
    }
  }
  // Fills [form] from the object as it is now. A value too long for a field is not put in one: its start shows until it is cleared.
  fun fill(form: ObjectEdits.Kind) {
    put(held(form)?.takeUnless(ObjectEdits::tooLong).orEmpty())
    cleared = false
    remove = false
    revealed = false
    hold.take(markOf(form))
  }
  fun start(form: ObjectEdits.Kind, at: Int = 0) {
    name = ""
    slot = at
    fill(form)
    hold.touched = false
  }
  // The name a chip or the keyboard gives is another place to write to: Remove was asked for the one before.
  fun pick(form: ObjectEdits.Kind, chosen: String) {
    name = chosen
    fill(form)
  }
  fun type(form: ObjectEdits.Kind, typed: String) {
    name = typed
    remove = false
    hold.touched = true
    hold.take(markOf(form))
  }

  // The form it opens on is filled as one picked from the list is.
  var opening by rememberSaveable { mutableStateOf(opensOn != null) }
  LaunchedEffect(Unit) {
    if (opening) opensOn?.let { start(it.kind, if (it.memoryOf == null) 0 else SLOTS.indexOfFirst { s -> s.limit && s.resource == "memory" }) }
    opening = false
  }

  // A form restored after the process ended has its key and not its value, which may be a credential: it starts again from the
  // object, rather than empty and ready to be sent.
  LaunchedEffect(Unit) {
    val restored = kind
    if (sensitive && restored != null && value.text.isEmpty()) {
      fill(restored)
      hold.touched = false
    }
  }

  Sheet(onDismissRequest = onCancel, sheetState = rememberSheetState()) {
    // The buttons stay in view under the part that scrolls, on top of the keyboard.
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      val form = kind
      if (form == null) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          SheetTitle(stringResource(R.string.edit))
          refused?.let { AnswerError(it) }
          val yamlLong = remember(source.obj) { ObjectEdits.tooLongForYaml(SecretText.open(source.obj)) }
          // A Secret may hold a Helm release, hundreds of kilobytes on one line.
          val whole = onForm?.takeUnless { secret && yamlLong }
          val credential = remember(source.obj, offered) { offered.any { InlineCredentials.isSpecField(source.obj, it.name) } }
          editRows(source.kinds, form = whole != null, credential).forEach { k ->
            if (k == null) {
              Choice(stringResource(R.string.edit_form)) { whole?.invoke() }
              return@forEach
            }
            val reason =
              when {
                k == ObjectEdits.Kind.SIZE -> ObjectEdits.sizeBlocked(source.expansion)?.text()
                k == ObjectEdits.Kind.RESOURCES -> ObjectEdits.resizeBlocked(source.obj)?.text()
                k != ObjectEdits.Kind.FIELD || offered.isNotEmpty() -> null
                schema is SchemaRead.Reading -> stringResource(R.string.edit_field_reading)
                schema is SchemaRead.Failed -> stringResource(R.string.edit_field_failed)
                else -> stringResource(R.string.edit_field_none)
              }
            Choice(stringResource(titleOf(k)), enabled = reason == null, reason = reason) {
              start(k)
              kind = k
            }
          }
          Choice(stringResource(R.string.edit_yaml), enabled = !yamlLong, reason = if (yamlLong) stringResource(R.string.edit_yaml_long) else null, onClick = onYaml)
        }
      } else {
        val field = offered.firstOrNull { it.name == name }
        // What [name] holds now, when too long for a field and not cleared yet: its start shows in place of the field.
        // Worked out from the key, not kept: a restored sheet or a typed name finds it again.
        val long: String? =
          remember(source.obj, form, name, container, field, cleared) {
            val key = name.trim()
            if (cleared) null
            else
              when (form) {
                ObjectEdits.Kind.DATA -> ObjectEdits.data(source.obj)[key]
                ObjectEdits.Kind.LABEL -> ObjectEdits.labels(source.obj)[key]
                ObjectEdits.Kind.ANNOTATION -> ObjectEdits.annotations(source.obj)[key]
                ObjectEdits.Kind.ENV -> containers.firstOrNull { it.name == container }?.env?.firstOrNull { it.name == key }?.value
                ObjectEdits.Kind.FIELD -> field?.let { SchemaFields.value(source.obj, it) }
                else -> null
              }?.takeIf(ObjectEdits::tooLong)
          }
        val edit: ObjectEdit? = if (long != null && !remove) null else editOf(form, value.text.takeIf { !remove })
        // Somebody else changed this same value since the form took it: a review now would undo their change without a word.
        val live = remember(source.obj, form, container, name, slot, field) { markOf(form) }
        // Nothing typed yet: the form follows the cluster.
        val follows = hold.follows(live)
        LaunchedEffect(follows) { if (follows) fill(form) }
        val refusal = remember(source.obj, edit) { edit?.let { ObjectEdits.refusal(source.obj, it) } }
        // A refusal is about the name or key when another value would be refused too; it shows under that field.
        val onName = remember(source.obj, edit, refusal) { edit != null && refusal != null && aboutName(source.obj, edit) }
        val shown = refusal?.takeIf { hold.touched }?.text()
        val review = {
          hold.touched = true
          if (edit != null && refusal == null && hold.reviewable(live)) onReview(edit)
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { kind = null }, modifier = Modifier.offset(x = (-12).dp)) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.edit_back)) }
            SheetTitle(stringResource(titleOf(form)), Modifier.offset(x = (-8).dp))
          }
          if (form in ON_CONTAINER && containers.size > 1) {
            Label(R.string.edit_container)
            Chips(containers.map { it.name }, selected = container) { chosen ->
              container = chosen
              start(form, slot)
            }
          }
          // The one field of a form takes the keyboard when the form opens, unless it offers what to pick.
          val first = remember { FocusRequester() }
          if (form == ObjectEdits.Kind.IMAGE || form == ObjectEdits.Kind.RESOURCES) LaunchedEffect(form, slot, container, remove) { if (!remove) { val _ = runCatching { first.requestFocus() } } }
          when (form) {
            ObjectEdits.Kind.SIZE -> {
              ClaimUsed(source.obj)
              val sizes = remember(source.obj) { ObjectEdits.sizes(source.obj) }
              if (sizes.isNotEmpty()) Chips(sizes, selected = value.text) { put(it); hold.touched = true }
              Field(R.string.edit_field_size, value, shown, onDone = review) { value = it; hold.touched = true }
              val alone = ClaimGrowth.setBy(source.obj)?.let { txt(R.string.edit_size_set_by, it.kind, it.name) } ?: source.ofSet?.let { txt(R.string.edit_size_of_set, it.name) }
              alone?.let { Caution(it) }
              val growth = remember(source.obj) { ClaimGrowth.of(source.obj) }
              Text(growth?.let { stringResource(R.string.edit_size_growing, it.from, it.to) } ?: stringResource(R.string.edit_size_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ObjectEdits.Kind.IMAGE -> Field(R.string.edit_field_image, value, shown, Modifier.focusRequester(first), onDone = review) { value = it; hold.touched = true }
            ObjectEdits.Kind.ENV -> {
              val env = picked?.env.orEmpty()
              if (env.isNotEmpty()) {
                Label(R.string.edit_existing)
                Chips(env.map { it.name }, selected = name) { chosen ->
                  pick(form, chosen)
                  // Picking a variable changes nothing yet; one that cannot be edited says so at once.
                  hold.touched = env.first { it.name == chosen }.source != null
                }
              }
              NameField(R.string.edit_field_name, name, shown.takeIf { onName }, onDone = review.takeIf { remove }) { type(form, it) }
              if (!remove) long?.let { HeldValue(it, sensitive) { put(""); cleared = true; hold.touched = true } } ?: Field(R.string.edit_field_value, value, shown.takeIf { !onName }, onDone = review) { value = it; hold.touched = true }
              if (env.any { it.name == name }) RemoveChip(remove) { remove = !remove; hold.touched = true }
            }
            ObjectEdits.Kind.LABEL, ObjectEdits.Kind.ANNOTATION -> {
              val annotation = form == ObjectEdits.Kind.ANNOTATION
              val now = remember(source.obj, annotation) { if (annotation) ObjectEdits.annotations(source.obj) else ObjectEdits.labels(source.obj) }
              if (now.isNotEmpty()) {
                Label(R.string.edit_existing)
                Chips(now.keys.toList(), selected = name) { chosen ->
                  pick(form, chosen)
                  hold.touched = ObjectEdits.systemOwned(chosen)
                }
              }
              NameField(R.string.edit_field_key, name, shown.takeIf { onName }, onDone = review.takeIf { remove }) { type(form, it) }
              // An annotation may hold several lines: its Enter key is a line break.
              if (!remove) long?.let { HeldValue(it, sensitive) { put(""); cleared = true; hold.touched = true } } ?: Field(R.string.edit_field_value, value, shown.takeIf { !onName }, singleLine = !annotation, onDone = review) { value = it; hold.touched = true }
              if (name in now) RemoveChip(remove) { remove = !remove; hold.touched = true }
            }
            ObjectEdits.Kind.DATA -> {
              val now = remember(source.obj) { ObjectEdits.data(source.obj) }
              if (now.isNotEmpty()) {
                Label(R.string.edit_existing)
                Chips(now.keys.toList(), selected = name) { chosen ->
                  pick(form, chosen)
                  // Picking a key changes nothing yet; one whose value is not text says so at once.
                  hold.touched = now[chosen] == null
                }
              }
              NameField(R.string.edit_field_key, name, shown.takeIf { onName }, onDone = review.takeIf { remove }) { type(form, it) }
              // The value of a key is often a file: its Enter key is a line break.
              if (!remove) long?.let { HeldValue(it, sensitive) { put(""); cleared = true; hold.touched = true } } ?: run {
                if (secret) SecretField(value, revealed, shown.takeIf { !onName }, onReveal = { revealed = !revealed }) { value = it; hold.touched = true }
                else Field(R.string.edit_field_value, value, shown.takeIf { !onName }, singleLine = false, onDone = review) { value = it; hold.touched = true }
              }
              if (name in now) RemoveChip(remove) { remove = !remove; hold.touched = true }
            }
            ObjectEdits.Kind.FIELD -> {
              Label(R.string.edit_field_pick)
              Chips(offered.map { it.name }, selected = name) { chosen ->
                pick(form, chosen)
                hold.touched = false
              }
              if (field != null) {
                val now = remember(source.obj, field) { SchemaFields.value(source.obj, field) }
                if (!remove) long?.let { HeldValue(it, sensitive) { put(""); cleared = true; hold.touched = true } } ?: run {
                  when (field.type) {
                    SchemaField.Type.BOOLEAN ->
                      SwitchRow(field.name, value.text == "true", { put(it.toString()); hold.touched = true }, titleStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Mono), inset = false)
                    SchemaField.Type.CHOICE -> {
                      Label(R.string.edit_field_value)
                      Chips(field.choices, selected = value.text) { put(it); hold.touched = true }
                    }
                    SchemaField.Type.INTEGER -> Field(R.string.edit_field_value, value, shown, keyboard = KeyboardType.Number, onDone = review) { value = it; hold.touched = true }
                    SchemaField.Type.TEXT ->
                      if (InlineCredentials.isSpecField(source.obj, field.name)) SecretField(value, revealed, shown, onReveal = { revealed = !revealed }) { value = it; hold.touched = true }
                      else Field(R.string.edit_field_value, value, shown, onDone = review) { value = it; hold.touched = true }
                  }
                }
                // A switch and a list of choices have no field to say a refusal under.
                if (remove || field.type == SchemaField.Type.BOOLEAN || field.type == SchemaField.Type.CHOICE) shown?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (now == null) {
                  Text(field.default?.let { stringResource(R.string.edit_field_unset_default, it) } ?: stringResource(R.string.edit_field_unset), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (field.help.isNotEmpty()) Text(field.help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (now != null && !field.required) RemoveChip(remove) { remove = !remove; hold.touched = true }
              }
            }
            ObjectEdits.Kind.RESOURCES -> {
              val now = picked?.resources?.get(SLOTS[slot].key)
              FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SLOTS.forEachIndexed { i, s ->
                  FilterChip(
                    selected = slot == i,
                    onClick = { start(form, i) },
                    label = { Text(stringResource(s.label)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                  )
                }
              }
              if (!remove) Field(R.string.edit_field_quantity, value, shown, Modifier.focusRequester(first), onDone = review) { value = it; hold.touched = true }
              if (!remove) SLOTS[slot].let { s -> WeekUsed(source.obj, container, s.resource, limit = value.text.takeIf { s.limit && s.resource == ContainerResources.MEMORY }) }
              if (now == null) Text(stringResource(R.string.edit_resource_unset), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              else if (!ObjectEdits.pod(source.obj)) RemoveChip(remove) { remove = !remove; hold.touched = true }
              if (now == null || remove) SLOTS[slot].let { s -> NamespaceDefault(source.obj, picked?.resources.orEmpty(), s.resource, s.limit) }
              if (ObjectEdits.together(source.obj)) Text(stringResource(R.string.edit_resize_together), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
        // In view over the button it turns off, however far the form is scrolled.
        if (hold.asks(live)) ChangedMeanwhile(onStartOver = { fill(form); hold.touched = false }, onKeep = { hold.take(live) })
        Button(enabled = edit != null && refusal == null && hold.reviewable(live), onClick = review, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.edit_review)) }
      }
      TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

/**
 * The rows of the list for [kinds], null standing for the form of all the fields, there with
 * [form]. That form takes the place of the one of a single `spec` field, at the same spot so no
 * row moves under a finger. Both stay when one of those fields is a [credential], which the form
 * of all the fields leaves out.
 */
internal fun editRows(kinds: List<ObjectEdits.Kind>, form: Boolean, credential: Boolean): List<ObjectEdits.Kind?> =
  when {
    !form -> kinds
    ObjectEdits.Kind.FIELD !in kinds -> kinds + null
    else -> kinds.flatMap { if (it != ObjectEdits.Kind.FIELD) listOf(it) else if (credential) listOf(it, null) else listOf(null) }
  }

/** Says that the value the form was filled with is another one on the cluster now, and what to do of it. */
@Composable
private fun ChangedMeanwhile(onStartOver: () -> Unit, onKeep: () -> Unit) {
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp)) {
      Text(stringResource(R.string.edit_changed), style = MaterialTheme.typography.bodyMedium)
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onStartOver, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yaml_start_over)) }
        TextButton(onClick = onKeep, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.edit_keep)) }
      }
    }
  }
}

/** One edit to pick, named in a line; [reason] says why it cannot be picked. */
@Composable
private fun Choice(label: String, enabled: Boolean = true, reason: String? = null, onClick: () -> Unit) {
  Surface(onClick = onClick, enabled = enabled, shape = Corners.card, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(label, style = MaterialTheme.typography.titleMedium, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        reason?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
      }
      if (enabled) Icon(painterResource(R.drawable.ic_chevron), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
  }
}

@Composable
private fun Label(text: Int) {
  Text(stringResource(text), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Names to pick one from, in mono: containers, variables, keys. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(names: List<String>, selected: String, onPick: (String) -> Unit) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    names.forEach { n -> FilterChip(selected = n == selected, onClick = { onPick(n) }, label = { Text(n, fontFamily = Mono) }, modifier = Modifier.heightIn(min = 48.dp)) }
  }
}

@Composable
private fun RemoveChip(on: Boolean, toggle: () -> Unit) {
  FilterChip(selected = on, onClick = toggle, label = { Text(stringResource(R.string.edit_remove)) }, modifier = Modifier.heightIn(min = 48.dp))
}

/**
 * A field for text a cluster reads as typed: no autocorrect, no capital put in. [error] shows
 * under it, why the edit is refused. On a field of one line the keyboard's action key is Done
 * and calls [onDone].
 */
@Composable
private fun Field(
  label: Int,
  value: TextFieldValue,
  error: String?,
  modifier: Modifier = Modifier,
  singleLine: Boolean = true,
  keyboard: KeyboardType = KeyboardType.Ascii,
  onDone: () -> Unit,
  onChange: (TextFieldValue) -> Unit,
) {
  OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(stringResource(label)) },
    singleLine = singleLine,
    isError = error != null,
    supportingText = error?.let { { Text(it) } },
    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = keyboard, imeAction = if (singleLine) ImeAction.Done else ImeAction.Default),
    keyboardActions = KeyboardActions(onDone = { onDone() }),
    modifier = modifier.fillMaxWidth(),
  )
}

/**
 * A value that holds a credential: a key of a Secret, of several lines, or a field that holds one
 * in clear ([InlineCredentials]). Until [revealed] it shows as dots, what is
 * there and what is typed alike, and a field of dots offers no copy or cut. The keyboard is
 * asked for a password, so it keeps and suggests nothing of it.
 *
 * On the text field that takes a value: the masked one that holds a state gives an accessibility
 * service the secret behind its dots, and holds a single line, which would break a certificate.
 */
@Suppress("DEPRECATION")
@Composable
private fun SecretField(value: TextFieldValue, revealed: Boolean, error: String?, onReveal: () -> Unit, onChange: (TextFieldValue) -> Unit) {
  SecureWindow(revealed)
  SensitiveCopies {
    Row(verticalAlignment = Alignment.Top) {
      OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(R.string.edit_field_value)) },
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
        visualTransformation = if (revealed) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
        modifier = Modifier.weight(1f),
      )
      TextButton(onClick = onReveal, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(if (revealed) R.string.object_hide else R.string.object_show)) }
    }
  }
}

/** The name or key an edit is about. Its action key goes to the value under it, or is Done ([onDone]) when the edit has no value. */
@Composable
private fun NameField(label: Int, value: String, error: String?, onDone: (() -> Unit)?, onChange: (String) -> Unit) {
  OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(stringResource(label)) },
    singleLine = true,
    isError = error != null,
    supportingText = error?.let { { Text(it) } },
    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done),
    keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
    modifier = Modifier.fillMaxWidth(),
  )
}

/** Whether what refuses [edit] is its name or key: a removal has nothing else, and a set is refused with any other value too. */
private fun aboutName(obj: kotlinx.serialization.json.JsonObject, edit: ObjectEdit): Boolean =
  when (edit) {
    is ObjectEdit.Env -> edit.value == null || ObjectEdits.refusal(obj, edit.copy(value = PROBE)) != null
    is ObjectEdit.Meta -> edit.value == null || ObjectEdits.refusal(obj, edit.copy(value = PROBE)) != null
    is ObjectEdit.Data -> edit.value == null || ObjectEdits.refusal(obj, edit.copy(value = PROBE)) != null
    is ObjectEdit.Image, is ObjectEdit.Resources, is ObjectEdit.Field, is ObjectEdit.Size -> false
  }

/** The form an edit opens on: that of [kind], and among the resources the memory limit of the container [memoryOf]. */
data class EditOpening(val kind: ObjectEdits.Kind, val memoryOf: String? = null)

/** One of the four numbers of a container's resources. */
private class Slot(val label: Int, val resource: String, val limit: Boolean) {
  val key = "${if (limit) "limits" else "requests"}.$resource"
}

private val SLOTS =
  listOf(
    Slot(R.string.edit_cpu_request, "cpu", false),
    Slot(R.string.edit_cpu_limit, "cpu", true),
    Slot(R.string.edit_memory_request, "memory", false),
    Slot(R.string.edit_memory_limit, "memory", true),
  )

/** A value no object holds and every edit takes. */
private const val PROBE = "lookout-probe"

private val ON_CONTAINER = setOf(ObjectEdits.Kind.IMAGE, ObjectEdits.Kind.ENV, ObjectEdits.Kind.RESOURCES)

private fun titleOf(kind: ObjectEdits.Kind) =
  when (kind) {
    ObjectEdits.Kind.SIZE -> R.string.edit_size
    ObjectEdits.Kind.IMAGE -> R.string.edit_image
    ObjectEdits.Kind.ENV -> R.string.edit_env
    ObjectEdits.Kind.RESOURCES -> R.string.edit_resources
    ObjectEdits.Kind.DATA -> R.string.edit_data
    ObjectEdits.Kind.FIELD -> R.string.edit_field
    ObjectEdits.Kind.LABEL -> R.string.edit_label
    ObjectEdits.Kind.ANNOTATION -> R.string.edit_annotation
  }

/**
 * A value too long for a field, or compressed (a Helm release, a dashboard kept inline): its start,
 * or its mask when it may be a credential, and its size. Clearing it is how a new value is typed:
 * the field then starts empty, and the review replaces the value whole.
 */
@Composable
private fun HeldValue(text: String, sensitive: Boolean, onClear: () -> Unit) {
  Surface(shape = Corners.inset, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(if (sensitive) MASK else text.take(KeyValue.FOLD_CHARS) + " …", fontFamily = Mono, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
      Text(stringResource(R.string.edit_value_held, text.length), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      TextButton(onClick = onClear, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.edit_value_clear)) }
    }
  }
}
