package casa.nerds.lookout.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import casa.nerds.lookout.kube.YamlToken
import casa.nerds.lookout.kube.YamlTokens

/** [yaml] with its values in the first text color and its keys and markers in the second. */
@Composable
fun highlightedYaml(yaml: String): AnnotatedString {
  val scheme = MaterialTheme.colorScheme
  return remember(yaml, scheme) { highlightYaml(yaml, scheme) }
}

/** [yaml] colored from [scheme], for a caller that colors text as it is typed. */
fun highlightYaml(yaml: String, scheme: ColorScheme): AnnotatedString =
  buildAnnotatedString {
    append(yaml)
    YamlTokens.of(yaml).forEach { span ->
      val color =
        when (span.token) {
          // Values are what is read; keys, what frames them and what stands in for them step back.
          YamlToken.STRING, YamlToken.NUMBER, YamlToken.LITERAL -> scheme.onSurface
          YamlToken.KEY, YamlToken.PUNCT, YamlToken.COMMENT, YamlToken.HIDDEN -> scheme.onSurfaceVariant
        }
      addStyle(SpanStyle(color = color), span.start, span.end)
    }
  }
