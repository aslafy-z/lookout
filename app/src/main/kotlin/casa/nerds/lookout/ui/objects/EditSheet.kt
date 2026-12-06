package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ObjectEdit
import casa.nerds.lookout.kube.ObjectEdits
import casa.nerds.lookout.ui.theme.Mono

/**
 * The targeted edits of an object: first the ones its kind takes, then the few fields of the
 * one picked, prefilled from the object. An edit that would be refused says why here, before any
 * request. [onReview] gets the edit to check and confirm in [ConfirmWrite].
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditSheet(source: ObjectEdits.Source, onCancel: () -> Unit, onReview: (ObjectEdit) -> Unit) {
  var kind by rememberSaveable { mutableStateOf<ObjectEdits.Kind?>(null) }
  val containers = remember(source.obj) { ObjectEdits.containers(source.obj) }
  var container by rememberSaveable { mutableStateOf(containers.firstOrNull()?.name.orEmpty()) }
  var name by rememberSaveable { mutableStateOf("") }
  var value by rememberSaveable { mutableStateOf("") }
  var remove by rememberSaveable { mutableStateOf(false) }
  var slot by rememberSaveable { mutableIntStateOf(0) }
  // A form says nothing against what it was opened with: only what the person typed or picked is judged aloud.
  var touched by rememberSaveable { mutableStateOf(false) }
  val picked = containers.firstOrNull { it.name == container }
  // The fields of [form] as [of] holds them now: what the object runs is where a change of it starts.
  fun start(form: ObjectEdits.Kind, of: ObjectEdits.Container?, at: Int = 0) {
    name = ""
    value =
      when (form) {
        ObjectEdits.Kind.IMAGE -> of?.image.orEmpty()
        ObjectEdits.Kind.RESOURCES -> of?.resources?.get(SLOTS[at].key).orEmpty()
        else -> ""
      }
    remove = false
    slot = at
    touched = false
  }

  ModalBottomSheet(onDismissRequest = onCancel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      val form = kind
      if (form == null) {
        Text(stringResource(R.string.edit_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.edit_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        source.kinds.forEach { k ->
          Surface(
            onClick = {
              start(k, picked)
              kind = k
            },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
          ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
              Text(stringResource(titleOf(k)), style = MaterialTheme.typography.titleMedium)
              Text(stringResource(hintOf(k)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
        }
      } else {
        Text(stringResource(titleOf(form)), style = MaterialTheme.typography.headlineSmall)
        if (form in ON_CONTAINER && containers.size > 1) {
          Label(R.string.edit_container)
          Chips(containers.map { it.name }, selected = container) { chosen ->
            container = chosen
            start(form, containers.first { it.name == chosen }, slot)
          }
        }
        val edit: ObjectEdit =
          when (form) {
            ObjectEdits.Kind.IMAGE -> {
              Field(R.string.edit_field_image, value) { value = it; touched = true }
              ObjectEdit.Image(container, value.trim())
            }
            ObjectEdits.Kind.ENV -> {
              val env = picked?.env.orEmpty()
              if (env.isNotEmpty()) {
                Label(R.string.edit_existing)
                Chips(env.map { it.name }, selected = name) { chosen ->
                  name = chosen
                  val now = env.first { it.name == chosen }
                  value = now.value.orEmpty()
                  // Picking a variable changes nothing yet; one that cannot be edited says so at once.
                  touched = now.source != null
                }
              }
              Field(R.string.edit_field_name, name) { name = it; touched = true }
              if (!remove) Field(R.string.edit_field_value, value) { value = it; touched = true }
              if (env.any { it.name == name }) RemoveChip(remove) { remove = !remove; touched = true }
              ObjectEdit.Env(container, name.trim(), value.takeIf { !remove })
            }
            ObjectEdits.Kind.LABEL, ObjectEdits.Kind.ANNOTATION -> {
              val annotation = form == ObjectEdits.Kind.ANNOTATION
              val now = remember(source.obj, annotation) { if (annotation) ObjectEdits.annotations(source.obj) else ObjectEdits.labels(source.obj) }
              if (now.isNotEmpty()) {
                Label(R.string.edit_existing)
                Chips(now.keys.toList(), selected = name) { chosen ->
                  name = chosen
                  value = now.getValue(chosen)
                  touched = ObjectEdits.systemOwned(chosen)
                }
              }
              Field(R.string.edit_field_key, name) { name = it; touched = true }
              if (!remove) Field(R.string.edit_field_value, value, singleLine = !annotation) { value = it; touched = true }
              if (name in now) RemoveChip(remove) { remove = !remove; touched = true }
              ObjectEdit.Meta(annotation, name.trim(), value.takeIf { !remove })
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
              Text(now?.let { stringResource(R.string.edit_resource_now, it) } ?: stringResource(R.string.edit_resource_unset), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              if (!remove) Field(R.string.edit_field_quantity, value) { value = it; touched = true }
              if (now != null) RemoveChip(remove) { remove = !remove; touched = true }
              ObjectEdit.Resources(container, SLOTS[slot].resource, SLOTS[slot].limit, value.trim().takeIf { !remove })
            }
          }
        val refusal = remember(source.obj, edit) { ObjectEdits.refusal(source.obj, edit) }
        if (touched && refusal != null) Text(refusal, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        Button(enabled = refusal == null, onClick = { onReview(edit) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.edit_review)) }
        if (source.kinds.size > 1) TextButton(onClick = { kind = null }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.edit_back)) }
      }
      TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.write_cancel)) }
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

/** A field for text a cluster reads as typed: no autocorrect, no capital put in. */
@Composable
private fun Field(label: Int, value: String, singleLine: Boolean = true, onChange: (String) -> Unit) {
  OutlinedTextField(
    value = value,
    onValueChange = onChange,
    label = { Text(stringResource(label)) },
    singleLine = singleLine,
    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
    modifier = Modifier.fillMaxWidth(),
  )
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

private val ON_CONTAINER = setOf(ObjectEdits.Kind.IMAGE, ObjectEdits.Kind.ENV, ObjectEdits.Kind.RESOURCES)

private fun titleOf(kind: ObjectEdits.Kind) =
  when (kind) {
    ObjectEdits.Kind.IMAGE -> R.string.edit_image
    ObjectEdits.Kind.ENV -> R.string.edit_env
    ObjectEdits.Kind.RESOURCES -> R.string.edit_resources
    ObjectEdits.Kind.LABEL -> R.string.edit_label
    ObjectEdits.Kind.ANNOTATION -> R.string.edit_annotation
  }

private fun hintOf(kind: ObjectEdits.Kind) =
  when (kind) {
    ObjectEdits.Kind.IMAGE -> R.string.edit_image_hint
    ObjectEdits.Kind.ENV -> R.string.edit_env_hint
    ObjectEdits.Kind.RESOURCES -> R.string.edit_resources_hint
    ObjectEdits.Kind.LABEL -> R.string.edit_label_hint
    ObjectEdits.Kind.ANNOTATION -> R.string.edit_annotation_hint
  }
