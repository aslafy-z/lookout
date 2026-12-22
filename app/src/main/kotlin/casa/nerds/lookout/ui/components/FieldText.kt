package casa.nerds.lookout.ui.components

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow

/**
 * The text of a field whose caller holds it as a string: what is typed is told to the caller,
 * and what the caller sets by itself (a cleared filter, a value picked from chips) replaces it.
 * It is not saved with the screen: it may be a credential.
 */
class FieldText(value: String) {
  val state = TextFieldState(value)

  private var onChange: (String) -> Unit = {}

  /**
   * What the action key of the keyboard does, set at each composition and read as the key is
   * pressed. Captured in the handler of the field, a release build goes on calling the first one.
   */
  internal var onDone: (() -> Unit)? = null
  private var held = value

  /** What the caller was told and has not given back yet, oldest first: a caller that gives it back late does not take the field back to it. */
  private val told = ArrayDeque<String>()
  private var last = value

  /** Tells the caller the text of the field if it does not know it: before what reads it, a keyboard action. */
  fun tell() {
    val text = state.text.toString()
    if (text == last) return
    last = text
    told += text
    onChange(text)
  }

  internal fun take(value: String, onChange: (String) -> Unit) {
    this.onChange = onChange
    if (value == held) return
    held = value
    val at = told.indexOf(value)
    if (at >= 0) {
      repeat(at + 1) { told.removeFirst() }
      return
    }
    told.clear()
    last = value
    if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
  }
}

/** The [FieldText] of a field that shows [value]. */
@Composable
fun rememberFieldText(value: String, onChange: (String) -> Unit): FieldText {
  val field = remember { FieldText(value) }
  SideEffect { field.take(value, onChange) }
  LaunchedEffect(field) { snapshotFlow { field.state.text.toString() }.collect { field.tell() } }
  return field
}
