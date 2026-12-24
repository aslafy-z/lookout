package casa.nerds.lookout.ui.search

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import casa.nerds.lookout.kube.ReadWord
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.ui.theme.LookoutTheme

/** The query as it was read: its filters in [filter], what the search leaves out in [ignored], the words looked for in the names as they are. */
@Suppress("DEPRECATION")
internal data class QueryColors(val filter: Color, val ignored: Color) : VisualTransformation {
  override fun filter(text: AnnotatedString): TransformedText {
    val spans =
      Search.words(text.text).mapNotNull { (range, role) ->
        val color =
          when (role) {
            ReadWord.Role.FILTER -> filter
            ReadWord.Role.IGNORED -> ignored
            ReadWord.Role.TEXT -> return@mapNotNull null
          }
        AnnotatedString.Range(SpanStyle(color = color), range.first, range.last + 1)
      }
    return TransformedText(AnnotatedString(text.text, spans), OffsetMapping.Identity)
  }
}

@Composable
internal fun rememberQueryColors(): QueryColors {
  val filter = MaterialTheme.colorScheme.primary
  val ignored = LookoutTheme.colors.textTertiary
  return remember(filter, ignored) { QueryColors(filter, ignored) }
}

/** Whether [after] is [before] with several words put in at once: a paste, as a keyboard adds one word at a time. */
internal fun isPaste(before: String, after: String): Boolean {
  val start = before.commonPrefixWith(after).length
  val end = before.drop(start).commonSuffixWith(after.drop(start)).length
  return after.substring(start, after.length - end).trim().any(Char::isWhitespace)
}
