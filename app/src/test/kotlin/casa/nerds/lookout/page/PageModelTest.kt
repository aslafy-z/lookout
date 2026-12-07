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
}
