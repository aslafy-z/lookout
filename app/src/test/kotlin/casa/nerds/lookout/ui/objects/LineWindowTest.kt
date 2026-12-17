package casa.nerds.lookout.ui.objects

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LineWindowTest {

  private val text = "a: 1\nb: 2\nc: 3\nd: 4\n"
  private val lines = 5

  @Test
  fun `a window spans its lines without the break that closes the last`() {
    val r = LineWindow(1, 2).range(text, lines)
    assertEquals("b: 2\nc: 3", text.substring(r.min, r.max))
  }

  @Test
  fun `a window that reaches the last line ends with the text`() {
    val r = LineWindow(3, 10).within(lines).range(text, lines)
    assertEquals("d: 4\n", text.substring(r.min, r.max))
    assertEquals(TextRange(0, text.length), LineWindow(0, 5).range(text, lines))
  }

  @Test
  fun `a window stays within the text`() {
    assertEquals(LineWindow(4, 1), LineWindow(9, 3).within(lines))
    assertEquals(LineWindow(0, 5), LineWindow(0, 300).within(lines))
    assertEquals(LineWindow(0, 1), LineWindow(0, 1).within(1))
  }

  @Test
  fun `around takes the lines asked for and more on each side`() {
    assertEquals(LineWindow(90, 120), LineWindow.around(100, 200, 10, 1000))
    assertEquals(LineWindow(0, 30), LineWindow.around(5, 20, 10, 1000))
    assertEquals(LineWindow(980, 20), LineWindow.around(990, 1000, 10, 1000))
  }

  @Test
  fun `the line of an offset counts the breaks before it`() {
    assertEquals(0, lineAt(text, 0))
    assertEquals(1, lineAt(text, 5))
    assertEquals(4, lineAt(text, text.length))
  }

  @Test
  fun `the part of a value holds its cursor moved into it, kept within it`() {
    val range = LineWindow(1, 2).range(text, lines)
    assertEquals(TextFieldValue("b: 2\nc: 3", TextRange(3)), windowOf(TextFieldValue(text, TextRange(8)), range))
    assertEquals(TextRange(0), windowOf(TextFieldValue(text, TextRange(1)), range).selection)
    assertEquals(TextRange(9), windowOf(TextFieldValue(text, TextRange(18)), range).selection)
  }

  @Test
  fun `a composition outside the part is not carried into it`() {
    val range = LineWindow(1, 1).range(text, lines)
    assertNull(windowOf(TextFieldValue(text, TextRange(12), composition = TextRange(10, 12)), range).composition)
    assertEquals(TextRange(0, 1), windowOf(TextFieldValue(text, TextRange(6), composition = TextRange(5, 6)), range).composition)
  }

  @Test
  fun `what the field makes of its part goes back in place`() {
    val value = TextFieldValue(text, TextRange(8))
    val range = LineWindow(1, 2).range(text, lines)
    val typed = TextFieldValue("b: 22\nnew: x\nc: 3", TextRange(12), composition = TextRange(11, 12))
    val back = withWindow(value, range, typed)
    assertEquals("a: 1\nb: 22\nnew: x\nc: 3\nd: 4\n", back.text)
    assertEquals(TextRange(17), back.selection)
    assertEquals(TextRange(16, 17), back.composition)
    // The part read again from the text it went back into is what the field made.
    assertEquals(typed, windowOf(back, LineWindow(1, 3).range(back.text, 6)))
  }
}
