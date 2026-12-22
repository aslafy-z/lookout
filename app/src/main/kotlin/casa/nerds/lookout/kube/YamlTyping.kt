package casa.nerds.lookout.kube

import kotlin.math.abs

/** A text with its selection, [start] and [end] in order; a cursor when they are equal. */
data class Typed(val text: String, val start: Int, val end: Int = start)

/**
 * What the keys of the YAML editor do to a text and its selection: indentation by line, the
 * characters a phone keyboard hides, and the indent a new line starts with.
 */
object YamlTyping {

  const val INDENT = "  "

  /** Two more spaces in front of every line the selection touches. */
  fun indent(t: Typed): Typed {
    val from = lineStart(t.text, t.start)
    val block = t.text.substring(from, t.end)
    val shifted = block.split('\n').joinToString("\n") { INDENT + it }
    return Typed(t.text.replaceRange(from, t.end, shifted), t.start + INDENT.length, t.end + shifted.length - block.length)
  }

  /** Up to two spaces less in front of every line the selection touches. */
  fun outdent(t: Typed): Typed {
    val from = lineStart(t.text, t.start)
    val to = t.text.indexOf('\n', t.end).let { if (it < 0) t.text.length else it }
    val lines = t.text.substring(from, to).split('\n')
    val cut = lines.map { line -> line.takeWhile { it == ' ' }.length.coerceAtMost(INDENT.length) }
    val shifted = lines.mapIndexed { i, line -> line.drop(cut[i]) }.joinToString("\n")
    // The cursor follows its text and stays on its line.
    val start = (t.start - cut[0]).coerceAtLeast(from)
    val end = if (t.end == t.start) start else (t.end - cut.sum()).coerceAtLeast(start)
    return Typed(t.text.replaceRange(from, to, shifted), start, end)
  }

  /** [s] in place of the selection, the cursor after it. A quote comes as a pair, around the selection or the cursor. */
  fun insert(t: Typed, s: String): Typed =
    if (s == "\"" || s == "'") {
      val inner = t.text.substring(t.start, t.end)
      Typed(t.text.replaceRange(t.start, t.end, s + inner + s), t.start + 1, t.end + 1)
    } else {
      Typed(t.text.replaceRange(t.start, t.end, s), t.start + s.length)
    }

  /**
   * [after] with an indent put in when [after] is [before] with one line break typed: the
   * indent of the line above, to where its key starts under a list item (`- name: web` goes on
   * with the item's next key), two spaces deeper under a line that opens a block (`key:`). Null
   * when [after] is any other change, or when there is no indent to put in.
   */
  fun newline(before: Typed, after: Typed): Typed? {
    if (after.start != after.end || after.start == 0 || after.text[after.start - 1] != '\n') return null
    if (after.text.length != before.text.length - (before.end - before.start) + 1 || after.start != before.start + 1) return null
    if (!after.text.startsWith(before.text.substring(0, before.start)) || !after.text.endsWith(before.text.substring(before.end))) return null
    val above = after.text.substring(lineStart(after.text, after.start - 1), after.start - 1)
    val indent = " ".repeat(LEAD.find(above)!!.value.length) + if (above.trimEnd().endsWith(':')) INDENT else ""
    if (indent.isEmpty()) return null
    return Typed(after.text.replaceRange(after.start, after.start, indent), after.start + indent.length)
  }

  /** Where line [line], counted from 1, starts in [text]; the end of the text past its last line. */
  fun offsetOfLine(text: String, line: Int): Int {
    var at = 0
    repeat(line - 1) {
      at = text.indexOf('\n', at) + 1
      if (at == 0) return text.length
    }
    return at
  }

  private fun lineStart(text: String, at: Int): Int = text.lastIndexOf('\n', at - 1) + 1

  /** The indent of a line and the dashes of the list items it starts, up to its key. */
  private val LEAD = Regex("""^(?: *- +)* *""")
}

/**
 * The states a text went through, to undo and redo. Typing in a row is one step: a state
 * replaces the last one when it comes within [MERGE_MS] of it and each moved the text by one
 * character at most, a line break aside.
 */
class EditHistory(first: Typed) {
  private val states = mutableListOf(first)
  private var at = 0
  private var lastAt = 0L
  private var typing = false

  val canUndo: Boolean get() = at > 0
  val canRedo: Boolean get() = at < states.lastIndex

  /** Records [state], reached at [now] in milliseconds; what could be redone is dropped. */
  fun push(state: Typed, now: Long) {
    val current = states[at]
    if (state.text == current.text) {
      states[at] = state
      return
    }
    while (states.lastIndex > at) states.removeAt(states.lastIndex)
    val small = abs(state.text.length - current.text.length) <= 1 && state.text.getOrNull(state.start - 1) != '\n'
    if (typing && small && now - lastAt < MERGE_MS) {
      states[at] = state
    } else {
      states += state
      at++
      if (states.size > MAX) {
        states.removeAt(0)
        at--
      }
    }
    typing = small
    lastAt = now
  }

  fun undo(): Typed? = if (canUndo) states[--at].also { typing = false } else null

  fun redo(): Typed? = if (canRedo) states[++at].also { typing = false } else null

  private companion object {
    const val MERGE_MS = 800L
    const val MAX = 200
  }
}
