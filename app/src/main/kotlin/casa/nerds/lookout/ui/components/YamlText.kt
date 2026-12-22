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

/**
 * The characters [from] to [to] of [yaml] as the YAML editor colors them: keys, markers and
 * comments in the second text color, and nothing else, the values taking the first one the field
 * draws in. Android looks through every span of a text for each line it lays out or draws: the
 * editor holds a part of a long text, with as few spans as the colors need. The whole text is
 * read, so a part that starts inside a block scalar reads it as one.
 */
fun highlightYamlRange(yaml: String, scheme: ColorScheme, from: Int, to: Int): AnnotatedString =
  buildAnnotatedString {
    append(yaml, from, to)
    for (span in YamlTokens.of(yaml)) {
      if (span.end <= from) continue
      if (span.start >= to) break
      when (span.token) {
        YamlToken.KEY, YamlToken.PUNCT, YamlToken.COMMENT, YamlToken.HIDDEN -> addStyle(SpanStyle(color = scheme.onSurfaceVariant), maxOf(span.start, from) - from, minOf(span.end, to) - from)
        YamlToken.STRING, YamlToken.NUMBER, YamlToken.LITERAL -> Unit
      }
    }
  }
