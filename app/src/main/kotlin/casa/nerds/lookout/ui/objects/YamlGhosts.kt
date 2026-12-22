package casa.nerds.lookout.ui.objects

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.withStyle
import casa.nerds.lookout.kube.SchemaSkeleton

/**
 * The hints of a skeleton's empty values ([SchemaSkeleton.Skeleton.hints]), drawn in gray after
 * `key: ` and never part of the text: copying, finding, undoing and sending see the text alone.
 * A line shows its hint while its value is empty: typing a value hides it, deleting the value
 * back brings it back. A line is known by its text without trailing blanks, so it keeps its hint
 * wherever lines are added or removed around it.
 */
class YamlGhosts(val hints: Map<String, SchemaSkeleton.Hint>) {

  /** A hint shown: [line] counted from 1, at [offset] of the text (the end of its line), saying [text] for [field]. */
  data class Ghost(val line: Int, val offset: Int, val field: String, val text: String)

  /** The hints [text] shows, in order. */
  fun of(text: String): List<Ghost> {
    if (hints.isEmpty()) return emptyList()
    val lines = text.split('\n')
    val shown = mutableListOf<Ghost>()
    var start = 0
    for ((i, line) in lines.withIndex()) {
      val hint = hints[line.trimEnd()]
      if (hint != null && !parent(line, lines, i + 1)) shown += Ghost(i + 1, start + line.length, hint.field, hint.text)
      start += line.length + 1
    }
    return shown
  }

  /** [text] with each hint in it, styled [style], for the editor to draw. */
  fun drawn(text: AnnotatedString, ghosts: List<Ghost>, style: SpanStyle): AnnotatedString =
    if (ghosts.isEmpty()) text
    else
      buildAnnotatedString {
        var at = 0
        for (g in ghosts) {
          append(text.subSequence(at, g.offset))
          withStyle(style) { append(shown(text.text, g)) }
          at = g.offset
        }
        append(text.subSequence(at, text.length))
      }

  /** Where a position of the text is in the text drawn with [ghosts], and back: a position inside a hint is the end of its line. */
  @Suppress("DEPRECATION")
  fun mapping(text: String, ghosts: List<Ghost>): OffsetMapping =
    if (ghosts.isEmpty()) OffsetMapping.Identity
    else
      object : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int = offset + ghosts.filter { it.offset < offset }.sumOf { shown(text, it).length }

        override fun transformedToOriginal(offset: Int): Int {
          var added = 0
          for (g in ghosts) {
            val start = g.offset + added
            if (offset <= start) return offset - added
            val length = shown(text, g).length
            if (offset <= start + length) return g.offset
            added += length
          }
          return offset - added
        }
      }

  /**
   * [next], what the field gives after [now]: a cursor put on a line that shows a hint goes to
   * the end of its line, after `key: `, where the value is typed. A selection, and any change of
   * the text, is left as it is.
   */
  fun snap(now: TextFieldValue, next: TextFieldValue): TextFieldValue {
    if (next.text != now.text || !next.selection.collapsed || next.selection == now.selection) return next
    val at = next.selection.start
    val ghost = of(next.text).firstOrNull { g -> at in lineStart(next.text, g.offset)..g.offset } ?: return next
    return if (at == ghost.offset) next else next.copy(selection = TextRange(ghost.offset))
  }

  /** What [g] draws: its hint, after a blank when its line has none at the end. */
  private fun shown(text: String, g: Ghost): String = if (g.offset > 0 && text[g.offset - 1] == ' ') g.text else " " + g.text

  private fun lineStart(text: String, end: Int): Int = text.lastIndexOf('\n', end - 1) + 1

  /** Whether [line], a key or a dash with nothing after it, opens the lines under it: the next line of [lines] from [from] that holds something is indented past its key (or its dash). */
  private fun parent(line: String, lines: List<String>, from: Int): Boolean {
    val next = (from until lines.size).firstNotNullOfOrNull { j -> lines[j].takeIf { it.isNotBlank() && !it.trimStart().startsWith("#") } } ?: return false
    val body = line.trimStart()
    val dash = line.length - body.length
    val column = if (line.trimEnd().endsWith("-")) dash else dash + body.length - body.removePrefix("-").trimStart().length
    return next.length - next.trimStart().length > column
  }
}
