package casa.nerds.lookout.ui.components

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest

/**
 * Text fields in [content] ask the keyboard to learn nothing from what is typed
 * (`IME_FLAG_NO_PERSONALIZED_LEARNING`) and to suggest and correct nothing, as it does for a
 * visible password: a shell command and a YAML object carry hostnames, paths, keys and now and
 * then a secret, which no word list helps with. A [multiLine] field keeps Enter a line break.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun NoImeLearning(multiLine: Boolean = false, content: @Composable () -> Unit) {
  InterceptPlatformTextInput(
    interceptor = { request, nextHandler ->
      nextHandler.startInputMethod(
        PlatformTextInputMethodRequest { attributes ->
          request.createInputConnection(attributes).also {
            attributes.imeOptions = attributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            val lines = if (multiLine) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
            attributes.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or lines
          }
        }
      )
    },
    content = content,
  )
}
