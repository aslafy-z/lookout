package casa.nerds.lookout.ui.objects

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import casa.nerds.lookout.kube.YamlTyping

/**
 * The lines of a text the YAML editor lays out: [count] lines from line [first], counted from 0.
 * A text field lays out and draws all its lines on every frame, so a text of thousands of lines
 * (a CRD) takes a field of the lines around the screen, and the editor stands in the height of
 * the others.
 */
internal data class LineWindow(val first: Int, val count: Int) {
  val end: Int get() = first + count

  operator fun contains(line: Int): Boolean = line in first until end

  /** This window within a text of [lines] lines: at least one line, none past the last. */
  fun within(lines: Int): LineWindow {
    val from = first.coerceIn(0, lines - 1)
    return LineWindow(from, count.coerceIn(1, lines - from))
  }

  /** Where it starts in [text], of [lines] lines, and where it ends: before the line break that closes its last line, or at the end. */
  fun range(text: String, lines: Int): TextRange {
    val start = YamlTyping.offsetOfLine(text, first + 1)
    return TextRange(start, if (end >= lines) text.length else YamlTyping.offsetOfLine(text, end + 1) - 1)
  }

  companion object {
    /** The lines from [from] to [to] (end exclusive) and [around] more on each side, in a text of [lines] lines. */
    fun around(from: Int, to: Int, around: Int, lines: Int): LineWindow {
      val first = (from - around).coerceAtLeast(0)
      return LineWindow(first, (to + around).coerceAtMost(lines) - first).within(lines)
    }
  }
}

/** The index of the line that holds [offset] in [text], counted from 0. */
internal fun lineAt(text: String, offset: Int): Int {
  var line = 0
  for (i in 0 until offset.coerceIn(0, text.length)) if (text[i] == '\n') line++
  return line
}

/** The part [range] of [value] as a value of its own: its selection and composition moved into it, kept within it. */
internal fun windowOf(value: TextFieldValue, range: TextRange): TextFieldValue {
  val length = range.length
  fun inside(r: TextRange) = TextRange((r.start - range.start).coerceIn(0, length), (r.end - range.start).coerceIn(0, length))
  val composition = value.composition?.takeIf { it.min >= range.min && it.max <= range.max }?.let(::inside)
  return TextFieldValue(value.text.substring(range.min, range.max), inside(value.selection), composition)
}

/** [value] with its part [range] replaced by [part], what the field of that part made of it. */
internal fun withWindow(value: TextFieldValue, range: TextRange, part: TextFieldValue): TextFieldValue {
  fun outside(r: TextRange) = TextRange(r.start + range.min, r.end + range.min)
  return TextFieldValue(value.text.replaceRange(range.min, range.max, part.text), outside(part.selection), part.composition?.let(::outside))
}
