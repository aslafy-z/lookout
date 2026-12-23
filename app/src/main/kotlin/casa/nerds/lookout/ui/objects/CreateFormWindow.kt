package casa.nerds.lookout.ui.objects

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import casa.nerds.lookout.navigation.ExplainKey
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.InsetField
import casa.nerds.lookout.ui.components.OutlinedButton
import casa.nerds.lookout.ui.components.PaneDialog
import casa.nerds.lookout.ui.components.Selectable
import casa.nerds.lookout.ui.components.TextButton
import casa.nerds.lookout.ui.components.UnderLock
import casa.nerds.lookout.ui.theme.Mono

/** What was typed in the form of a new object, by [CreateForm.Field.id]; [asked] once Review was tapped, from when what is missing shows. */
@Stable
internal class CreateFormState(typed: Map<String, String> = emptyMap(), asked: Boolean = false) {
  private val values = mutableStateMapOf<String, String>().apply { putAll(typed) }
  val typed: Map<String, String> get() = values.toMap()
  var asked by mutableStateOf(asked)

  operator fun get(field: CreateForm.Field): String = values[field.id].orEmpty()

  operator fun set(field: CreateForm.Field, text: String) {
    values[field.id] = text
  }

  val untouched: Boolean get() = values.values.all { it.isBlank() }

  /** What to say under [field]: a wrong text at once, an empty one only once the person asked for the review. */
  fun problem(field: CreateForm.Field): CreateForm.Problem? = CreateForm.problem(field, get(field))?.takeIf { asked || it != CreateForm.Problem.EMPTY }

  companion object {
    val Saver: Saver<CreateFormState, Any> =
      listSaver(
        save = { s -> listOf(s.asked.toString()) + s.typed.flatMap { listOf(it.key, it.value) } },
        restore = { l -> CreateFormState(l.drop(1).chunked(2).associate { it[0] to it[1] }, l[0].toBoolean()) },
      )
  }
}

/**
 * The form of a new object of [type] over the full screen: each of [fields] under its name in
 * the manifest, with its type and its default; a tap on the name opens what the schema says of
 * it. [onYaml] goes on in the YAML editor with what was typed. Review stays on and, while a
 * value is missing or wrong, shows which and puts the cursor on the first. Leaving with
 * something typed asks first.
 */
@Composable
internal fun CreateFormWindow(type: ResourceType, place: String, fields: List<CreateForm.Field>, state: CreateFormState, onYaml: () -> Unit, onReview: () -> Unit, onClose: () -> Unit) {
  var leaving by remember { mutableStateOf(false) }
  var describing by remember { mutableStateOf<CreateForm.Field?>(null) }
  val close = { if (state.untouched) onClose() else leaving = true }
  val focus = remember(fields) { fields.associate { it.id to FocusRequester() } }
  val half = editorHalf()
  val review = {
    state.asked = true
    val wrong = fields.firstOrNull { state.problem(it) != null }
    if (wrong == null) onReview() else { val _ = runCatching { focus.getValue(wrong.id).requestFocus() } }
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
          val (optional, required) = fields.partition { it.optional }
          required.forEach { f -> FormField(f, state, focus.getValue(f.id), last = f == fields.last(), onDescribe = { describing = f }) }
          if (optional.isNotEmpty()) Text(stringResource(R.string.create_form_optional), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
          optional.forEach { f -> FormField(f, state, focus.getValue(f.id), last = f == fields.last(), onDescribe = { describing = f }) }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
          OutlinedButton(onClick = onYaml, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.create_form_yaml)) }
          Button(onClick = review, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.yaml_review)) }
        }
      }
      LaunchedEffect(Unit) { if (state.untouched) { val _ = runCatching { focus.getValue(fields.first().id).requestFocus() } } }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FormField(field: CreateForm.Field, state: CreateFormState, focus: FocusRequester, last: Boolean, onDescribe: () -> Unit) {
  val problem =
    when (state.problem(field)) {
      CreateForm.Problem.EMPTY -> stringResource(R.string.create_form_empty)
      CreateForm.Problem.NOT_A_NUMBER -> stringResource(R.string.create_form_number)
      null -> null
    }
  val focusManager = LocalFocusManager.current
  Column {
    Row(
      Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.field_describe), onClick = onDescribe).heightIn(min = 48.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(field.label, fontFamily = Mono, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
      Text(field.type.word + field.default?.let { " = $it" }.orEmpty(), fontFamily = Mono, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        onDone = { if (last) focusManager.clearFocus() else { val _ = focusManager.moveFocus(FocusDirection.Down) } },
      )
    }
    problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp)) }
  }
}
