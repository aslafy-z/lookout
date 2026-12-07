package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import casa.nerds.lookout.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import casa.nerds.lookout.ui.components.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ObjectEdit
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/**
 * The edits of an object: first the ones its kind takes and the whole object as YAML ([onYaml];
 * [yaml] says whether this kind is opened as YAML), then the few fields of the one picked,
 * prefilled from the object. An edit that would be refused says why under the field it is
 * about, before any request. [onReview] gets the edit to check and confirm in [ConfirmWrite];
 * the Done key of the keyboard sends it there too.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditSheet(source: ObjectEdits.Source, yaml: Boolean, onCancel: () -> Unit, onYaml: () -> Unit, onReview: (ObjectEdit) -> Unit) {
  var kind by rememberSaveable { mutableStateOf<ObjectEdits.Kind?>(null) }
  val containers = remember(source.obj) { ObjectEdits.containers(source.obj) }
  var container by rememberSaveable { mutableStateOf(containers.firstOrNull()?.name.orEmpty()) }
  var name by rememberSaveable { mutableStateOf("") }
  var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
  var remove by rememberSaveable { mutableStateOf(false) }
  var slot by rememberSaveable { mutableIntStateOf(0) }
  // A form says nothing against what it was opened with: only what the person typed or picked is judged aloud.
  var touched by rememberSaveable { mutableStateOf(false) }
  val picked = containers.firstOrNull { it.name == container }
  // The cursor goes after a value put in a field: what is changed of an image is its end, the tag.
  fun put(text: String) {
    value = TextFieldValue(text, TextRange(text.length))
  }
  // The fields of [form] as [of] holds them now: what the object runs is where a change of it starts.
  fun start(form: ObjectEdits.Kind, of: ObjectEdits.Container?, at: Int = 0) {
    name = ""
    put(
      when (form) {
        ObjectEdits.Kind.IMAGE -> of?.image.orEmpty()
        ObjectEdits.Kind.RESOURCES -> of?.resources?.get(SLOTS[at].key).orEmpty()
        else -> ""
      }
    )
    remove = false
    slot = at
    touched = false
  }

  ModalBottomSheet(onDismissRequest = onCancel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    // The buttons stay in view under the part that scrolls, on top of the keyboard.
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding().imePadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      val form = kind
      if (form == null) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Text(stringResource(R.string.edit), style = MaterialTheme.typography.headlineSmall)
          source.kinds.forEach { k ->
            Choice(stringResource(titleOf(k))) {
              start(k, picked)
              kind = k
            }
          }
          Choice(stringResource(R.string.edit_yaml), enabled = yaml, reason = if (yaml) null else stringResource(R.string.edit_yaml_secret), onClick = onYaml)
        }
      } else {
        val edit: ObjectEdit =
          when (form) {
            ObjectEdits.Kind.IMAGE -> ObjectEdit.Image(container, value.text.trim())
            ObjectEdits.Kind.ENV -> ObjectEdit.Env(container, name.trim(), value.text.takeIf { !remove })
            ObjectEdits.Kind.LABEL, ObjectEdits.Kind.ANNOTATION -> ObjectEdit.Meta(form == ObjectEdits.Kind.ANNOTATION, name.trim(), value.text.takeIf { !remove })
            ObjectEdits.Kind.RESOURCES -> ObjectEdit.Resources(container, SLOTS[slot].resource, SLOTS[slot].limit, value.text.trim().takeIf { !remove })
          }
        val refusal = remember(source.obj, edit) { ObjectEdits.refusal(source.obj, edit) }
        // A refusal is about the name or key when another value would be refused too; it shows under that field.
        val onName = remember(source.obj, edit, refusal) { refusal != null && aboutName(source.obj, edit) }
        val shown = refusal?.takeIf { touched }?.text()
        val review = {
          touched = true
          if (refusal == null) onReview(edit)
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { kind = null }, modifier = Modifier.offset(x = (-12).dp)) { Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.edit_back)) }
            Text(stringResource(titleOf(form)), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.offset(x = (-8).dp))
          }
          if (form in ON_CONTAINER && containers.size > 1) {
            Label(R.string.edit_container)
            Chips(containers.map { it.name }, selected = container) { chosen ->
              container = chosen
              start(form, containers.first { it.name == chosen }, slot)
            }
          }
          // The one field of a form takes the keyboard when the form opens.
          val first = remember { FocusRequester() }
          if (form == ObjectEdits.Kind.IMAGE || form == ObjectEdits.Kind.RESOURCES) LaunchedEffect(form, slot, container, remove) { if (!remove) runCatching { first.requestFocus() } }
          when (form) {
            ObjectEdits.Kind.IMAGE -> Field(R.string.edit_field_image, value, shown, Modifier.focusRequester(first), onDone = review) { value = it; touched = true }
            ObjectEdits.Kind.ENV -> {
              val env = picked?.env.orEmpty()
              if (env.isNotEmpty()) {
                Label(R.string.edit_existing)
                Chips(env.map { it.name }, selected = name) { chosen ->
                  name = chosen
                  val now = env.first { it.name == chosen }
                  put(now.value.orEmpty())
                  // Picking a variable changes nothing yet; one that cannot be edited says so at once.
                  touched = now.source != null
                }
              }
              NameField(R.string.edit_field_name, name, shown.takeIf { onName }, onDone = review.takeIf { remove }) { name = it; touched = true }
              if (!remove) Field(R.string.edit_field_value, value, shown.takeIf { !onName }, onDone = review) { value = it; touched = true }
              if (env.any { it.name == name }) RemoveChip(remove) { remove = !remove; touched = true }
            }
            ObjectEdits.Kind.LABEL, ObjectEdits.Kind.ANNOTATION -> {
              val annotation = form == ObjectEdits.Kind.ANNOTATION
              val now = remember(source.obj, annotation) { if (annotation) ObjectEdits.annotations(source.obj) else ObjectEdits.labels(source.obj) }
              if (now.isNotEmpty()) {
                Label(R.string.edit_existing)
                Chips(now.keys.toList(), selected = name) { chosen ->
                  name = chosen
                  put(now.getValue(chosen))
                  touched = ObjectEdits.systemOwned(chosen)
                }
              }
              NameField(R.string.edit_field_key, name, shown.takeIf { onName }, onDone = review.takeIf { remove }) { name = it; touched = true }
              // An annotation may hold several lines: its Enter key is a line break.
              if (!remove) Field(R.string.edit_field_value, value, shown.takeIf { !onName }, singleLine = !annotation, onDone = review) { value = it; touched = true }
              if (name in now) RemoveChip(remove) { remove = !remove; touched = true }
            }
            ObjectEdits.Kind.RESOURCES -> {
              val now = picked?.resources?.get(SLOTS[slot].key)
              FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SLOTS.forEachIndexed { i, s ->
                  FilterChip(
                    selected = slot == i,
                    onClick = { start(form, picked, i) },
                    label = { Text(stringResource(s.label)) },
                    modifier = Modifier.heightIn(min = 48.dp),
                  )
                }
              }
              if (!remove) Field(R.string.edit_field_quantity, value, shown, Modifier.focusRequester(first), onDone = review) { value = it; touched = true }
              if (now == null) Text(stringResource(R.string.edit_resource_unset), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              else RemoveChip(remove) { remove = !remove; touched = true }
            }
          }
        }
        Button(enabled = refusal == null, onClick = review, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.edit_review)) }
      }
      TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
    }
  }
}

/** One edit to pick, named in a line; [reason] says why it cannot be picked. */
@Composable
private fun Choice(label: String, enabled: Boolean = true, reason: String? = null, onClick: () -> Unit) {
  Surface(onClick = onClick, enabled = enabled, shape = Corners.tile, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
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
private fun Field(label: Int, value: TextFieldValue, error: String?, modifier: Modifier = Modifier, singleLine: Boolean = true, onDone: () -> Unit, onChange: (TextFieldValue) -> Unit) {
  OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(stringResource(label)) },
    singleLine = singleLine,
    isError = error != null,
    supportingText = error?.let { { Text(it) } },
    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = if (singleLine) ImeAction.Done else ImeAction.Default),
    keyboardActions = KeyboardActions(onDone = { onDone() }),
    modifier = modifier.fillMaxWidth(),
  )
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
    is ObjectEdit.Image, is ObjectEdit.Resources -> false
  }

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
    ObjectEdits.Kind.IMAGE -> R.string.edit_image
    ObjectEdits.Kind.ENV -> R.string.edit_env
    ObjectEdits.Kind.RESOURCES -> R.string.edit_resources
    ObjectEdits.Kind.LABEL -> R.string.edit_label
    ObjectEdits.Kind.ANNOTATION -> R.string.edit_annotation
  }
