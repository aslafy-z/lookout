package casa.nerds.lookout.ui.shell

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.placeCursorAtEnd

/** What a shell takes of a text that comes from elsewhere. */
internal object Pasted {
  /** [text] with its line breaks as `\n`, its tabs, and nothing else that a screen does not show: no control character, nor a mark that turns the direction of what follows. */
  fun readable(text: CharSequence): String = text.toString().replace("\r\n", "\n").replace('\r', '\n').filter { it == '\n' || it == '\t' || !(it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069') }

  /** Keeps a field to what is [readable]. */
  val input = InputTransformation {
    val shown = readable(asCharSequence())
    if (!shown.contentEquals(asCharSequence())) {
      replace(0, length, shown)
      placeCursorAtEnd()
    }
  }
}
