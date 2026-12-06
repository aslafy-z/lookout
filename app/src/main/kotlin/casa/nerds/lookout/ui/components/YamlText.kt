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
import casa.nerds.lookout.ui.theme.LookoutColors
import casa.nerds.lookout.ui.theme.LookoutTheme

/** [yaml] with keys, values and markers in theme colors, so it reads in light and dark alike. */
@Composable
fun highlightedYaml(yaml: String): AnnotatedString {
  val scheme = MaterialTheme.colorScheme
  val colors = LookoutTheme.colors
  return remember(yaml, scheme, colors) { highlightYaml(yaml, scheme, colors) }
}

/** [yaml] colored from [scheme] and [colors], for a caller that colors text as it is typed. */
fun highlightYaml(yaml: String, scheme: ColorScheme, colors: LookoutColors): AnnotatedString =
  buildAnnotatedString {
    append(yaml)
    YamlTokens.of(yaml).forEach { span ->
      val color =
        when (span.token) {
          YamlToken.KEY -> scheme.primary
          YamlToken.STRING -> scheme.onSurface
          YamlToken.NUMBER, YamlToken.LITERAL -> colors.machine
          YamlToken.PUNCT, YamlToken.COMMENT -> scheme.onSurfaceVariant
          YamlToken.HIDDEN -> colors.healthWarn
        }
      addStyle(SpanStyle(color = color), span.start, span.end)
    }
  }
