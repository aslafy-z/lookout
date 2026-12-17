package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YamlTypingTest {

  private val text = "spec:\n  a: 1\n  b: 2\nend: x"

  @Test
  fun indentShiftsTheLineOfTheCursor() {
    assertEquals(Typed("spec:\n    a: 1\n  b: 2\nend: x", 12), YamlTyping.indent(Typed(text, 10)))
  }

  @Test
  fun indentShiftsEveryLineOfASelection() {
    val from = text.indexOf("a:")
    val to = text.indexOf("2") + 1
    val shifted = YamlTyping.indent(Typed(text, from, to))
    assertEquals("spec:\n    a: 1\n    b: 2\nend: x", shifted.text)
    assertEquals("a: 1\n    b: 2", shifted.text.substring(shifted.start, shifted.end))
  }

  @Test
  fun outdentTakesTwoSpacesAtMostAndKeepsTheCursorOnItsLine() {
    assertEquals(Typed("spec:\na: 1\n  b: 2\nend: x", 6), YamlTyping.outdent(Typed(text, 7)))
    assertEquals(Typed("spec:\na: 1\n  b: 2\nend: x", 8), YamlTyping.outdent(Typed(text, 10)))
    assertEquals(Typed(" a\nb", 1), YamlTyping.outdent(Typed("   a\nb", 3)))
    assertEquals(Typed(text, 2), YamlTyping.outdent(Typed(text, 2)))
  }

  @Test
  fun outdentShiftsEveryLineOfASelection() {
    val shifted = YamlTyping.outdent(Typed(text, text.indexOf("a:"), text.indexOf("2")))
    assertEquals("spec:\na: 1\nb: 2\nend: x", shifted.text)
    assertEquals("a: 1\nb: ", shifted.text.substring(shifted.start, shifted.end))
  }

  @Test
  fun aQuoteComesAsAPairAroundTheSelection() {
    assertEquals(Typed("a: \"\"", 4), YamlTyping.insert(Typed("a: ", 3), "\""))
    assertEquals(Typed("a: 'on'", 4, 6), YamlTyping.insert(Typed("a: on", 3, 5), "'"))
    assertEquals(Typed("a: x", 3), YamlTyping.insert(Typed("ab x", 1, 3), ": "))
    assertEquals(Typed("- x", 2), YamlTyping.insert(Typed("x", 0), "- "))
  }

  @Test
  fun aNewLineStartsWithTheIndentOfTheLineAbove() {
    val before = Typed("spec:\n  a: 1", 12)
    assertEquals(Typed("spec:\n  a: 1\n  ", 15), YamlTyping.newline(before, Typed("spec:\n  a: 1\n", 13)))
  }

  @Test
  fun aNewLineUnderAKeyThatOpensABlockGoesDeeper() {
    assertEquals(Typed("spec:\n  ", 8), YamlTyping.newline(Typed("spec:", 5), Typed("spec:\n", 6)))
    assertEquals(Typed("a:\n  b:\n    \n  c: 1", 12), YamlTyping.newline(Typed("a:\n  b:\n  c: 1", 7), Typed("a:\n  b:\n\n  c: 1", 8)))
    // Under a list item, the next line goes on with the item's keys.
    assertEquals(Typed("  - name: web\n    ", 18), YamlTyping.newline(Typed("  - name: web", 13), Typed("  - name: web\n", 14)))
    assertEquals(Typed("- - a:\n      ", 13), YamlTyping.newline(Typed("- - a:", 6), Typed("- - a:\n", 7)))
  }

  @Test
  fun anyOtherChangeIsLeftAsTyped() {
    assertNull(YamlTyping.newline(Typed("a: 1", 4), Typed("a: 12", 5)))
    assertNull(YamlTyping.newline(Typed("a: 1", 4), Typed("a: 1\n", 5)))
    // A paste that ends with a line break is not a line break typed.
    assertNull(YamlTyping.newline(Typed("  a", 3), Typed("  a b\n", 6)))
    assertNull(YamlTyping.newline(Typed("  a\n", 4), Typed("  a\n", 3)))
  }

  @Test
  fun aLineIsFoundByItsNumber() {
    assertEquals(0, YamlTyping.offsetOfLine(text, 1))
    assertEquals(6, YamlTyping.offsetOfLine(text, 2))
    assertEquals(text.indexOf("end"), YamlTyping.offsetOfLine(text, 4))
    assertEquals(text.length, YamlTyping.offsetOfLine(text, 9))
  }

  @Test
  fun typingInARowIsOneStepToUndo() {
    val history = EditHistory(Typed("a", 1))
    assertFalse(history.canUndo)
    history.push(Typed("ab", 2), 1_000)
    history.push(Typed("abc", 3), 1_200)
    history.push(Typed("abcd", 4), 1_400)
    assertEquals(Typed("a", 1), history.undo())
    assertFalse(history.canUndo)
    assertEquals(Typed("abcd", 4), history.redo())
    assertFalse(history.canRedo)
  }

  @Test
  fun aPauseALineBreakOrAKeyStartsAStep() {
    val history = EditHistory(Typed("a", 1))
    history.push(Typed("ab", 2), 1_000)
    history.push(Typed("abc", 3), 5_000)
    history.push(Typed("abc\n", 4), 5_100)
    history.push(Typed("abc\n  ", 6), 5_150)
    history.push(Typed("abc\n  d", 7), 5_200)
    assertEquals(Typed("abc\n  ", 6), history.undo())
    assertEquals(Typed("abc\n", 4), history.undo())
    assertEquals(Typed("abc", 3), history.undo())
    assertEquals(Typed("ab", 2), history.undo())
    assertEquals(Typed("a", 1), history.undo())
    assertNull(history.undo())
  }

  @Test
  fun aChangeAfterAnUndoDropsWhatCouldBeRedone() {
    val history = EditHistory(Typed("a", 1))
    history.push(Typed("ab", 2), 1_000)
    history.push(Typed("ab\n", 3), 3_000)
    history.undo()
    assertTrue(history.canRedo)
    history.push(Typed("abx", 3), 3_500)
    assertFalse(history.canRedo)
    assertEquals(Typed("ab", 2), history.undo())
  }

  @Test
  fun movingTheCursorIsNotAStep() {
    val history = EditHistory(Typed("ab", 2))
    history.push(Typed("ab", 0), 1_000)
    assertFalse(history.canUndo)
  }
}
