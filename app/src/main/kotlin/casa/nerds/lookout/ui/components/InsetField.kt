package casa.nerds.lookout.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono

/**
 * One line of text to type, in mono on the fill of a control: [placeholder] shows while it is
 * empty, [label] names it to a screen reader, [input] keeps out what it does not take, [onDone] is
 * the action key of the keyboard. The fill and the padding are drawn by the field
 * itself, so the keyboard opening keeps all of it in view, not only its line of text.
 */
@Composable
fun InsetField(
  value: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  placeholder: String? = null,
  label: String? = null,
  enabled: Boolean = true,
  keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
  input: InputTransformation? = null,
  onDone: (() -> Unit)? = null,
) {
  val field = rememberFieldText(value, onValueChange)
  SideEffect { field.onDone = onDone }
  val fill = MaterialTheme.colorScheme.surfaceContainerHigh
  BasicTextField(
    state = field.state,
    enabled = enabled,
    inputTransformation = input,
    lineLimits = TextFieldLineLimits.SingleLine,
    textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontFamily = Mono),
    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
    keyboardOptions = keyboardOptions,
    onKeyboardAction =
      if (onDone == null) null
      else
        KeyboardActionHandler {
          field.tell()
          field.onDone?.invoke()
        },
    modifier = modifier.fillMaxWidth().then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
    decorator = { text ->
      // One line, centred in the 48 dp of a control, up to a font scale of 2.
      Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(fill, Corners.inset).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
        if (field.state.text.isEmpty() && placeholder != null) Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        text()
      }
    },
  )
}
