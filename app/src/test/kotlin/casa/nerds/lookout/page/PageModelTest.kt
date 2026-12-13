package casa.nerds.lookout.page

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageModelTest {
  @Test
  fun aValueFoldsPastThreeLinesOrTwoHundredCharacters() {
    assertFalse(KeyValue("app.conf", "a=1\nb=2\nc=3").folds)
    assertTrue(KeyValue("app.conf", "a=1\nb=2\nc=3\nd=4").folds)
    assertFalse(KeyValue("token", "x".repeat(200)).folds)
    assertTrue(KeyValue("token", "x".repeat(201)).folds)
    // The newline that ends a file is no line of its own, and the row does not draw it.
    assertFalse(KeyValue("app.conf", "a=1\nb=2\nc=3\n").folds)
    assertEquals("a=1\nb=2", KeyValue("app.conf", "a=1\nb=2\n").text)
    assertEquals("first\r\nsecond", KeyValue("crlf.txt", "first\r\nsecond\r\n").text)
    // A binary value has no text to fold: its size stands for it.
    assertFalse(KeyValue("keystore", null).folds)
  }

  @Test
  fun aRowDrawsOnlyTheStartOfAHugeValueAndCopiesAllOfIt() {
    // A Helm release kept in a Secret: hundreds of kilobytes on one line.
    val release = "H4sI".repeat(120_000)
    val row = KeyValue("release", release, hidden = true)
    assertTrue(row.clipped)
    assertEquals(KeyValue.SHOW_CHARS, row.drawn?.length)
    assertEquals(release, row.value)
    val small = KeyValue("token", "x".repeat(KeyValue.SHOW_CHARS))
    assertFalse(small.clipped)
    assertEquals(small.text, small.drawn)
    assertFalse(KeyValue("keystore", null).clipped)
  }

  @Test
  fun onlyLinesTooLongToLayOutAreCut() {
    assertEquals(null, KeyValue.clippedLines("a: 1\nb: 2"))
    val cut = KeyValue.clippedLines("a: 1\nb: " + "x".repeat(KeyValue.SHOW_CHARS) + "\nc: 3")!!
    val lines = cut.lines()
    assertEquals(3, lines.size)
    assertEquals("a: 1", lines[0])
    assertTrue(lines[1].endsWith(" …"))
    assertEquals(KeyValue.SHOW_CHARS + 2, lines[1].length)
    assertEquals("c: 3", lines[2])
  }
}
