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
import casa.nerds.lookout.kube.YamlTyping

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

/**
 * [yaml] as the YAML editor colors it: the keys, markers and comments of [lines] (counted from
 * 0) in the second text color, and nothing else, the values taking the first one the field
 * draws in. Android looks through every span of a text for each line it lays out or draws, so
 * a text of thousands of lines colored whole takes seconds per letter typed: the editor colors
 * the lines around those on screen, with as few spans as the colors need.
 */
fun highlightYamlLines(yaml: String, scheme: ColorScheme, lines: IntRange): AnnotatedString {
  val from = YamlTyping.offsetOfLine(yaml, lines.first + 1)
  val to = YamlTyping.offsetOfLine(yaml, lines.last + 2)
  return buildAnnotatedString {
    append(yaml)
    for (span in YamlTokens.of(yaml)) {
      if (span.end <= from) continue
      if (span.start >= to) break
      when (span.token) {
        YamlToken.KEY, YamlToken.PUNCT, YamlToken.COMMENT, YamlToken.HIDDEN -> addStyle(SpanStyle(color = scheme.onSurfaceVariant), span.start, span.end)
        YamlToken.STRING, YamlToken.NUMBER, YamlToken.LITERAL -> Unit
      }
    }
  }
}
