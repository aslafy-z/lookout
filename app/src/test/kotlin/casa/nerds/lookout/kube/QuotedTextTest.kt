package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

/** What a text between quotes says, and where each of its characters is written. */
class QuotedTextTest {
  private fun said(raw: String, quote: Char) = QuotedText(raw, quote).text

  @Test
  fun anEscapeIsOneCharacter() {
    assertEquals("a \"b\"\n\\c/ é", said("""a \"b\"\n\\c\/ \u00e9""", '"'))
    assertEquals("aé\uFFFD", said("""\x61\u00E9\U0001F600""", '"'))
    assertEquals("one that is not known stays", """\q\u12""", said("""\q\u12""", '"'))
    assertEquals("it's \\n", said("""it''s \n""", '\''))
  }

  @Test
  fun aLineIsFoldedWhereOthersAreWritten() {
    assertEquals("a: b\nc: d e", said("a: b\\nc: d  \n   e", '"'))
    assertEquals("a: b\nc: d", said("a: b\n\n  c: d", '\''))
    assertEquals("ab", said("a\\\n  b", '"'))
    assertEquals("a blank that is an escape stays", "a  b\n", said("a\\ \n  b\\n", '"'))
    assertEquals("each is a line somebody meant", "a: b\n  c: d", said("a: b\n  c: d", '"'))
  }

  @Test
  fun aCharacterIsFoundWhereItIsWritten() {
    val raw = """a\n\"b\""""
    val text = QuotedText(raw, '"')
    assertEquals("a\n\"b\"", text.text)
    assertEquals(listOf("a", "\\n", "\\\"", "b", "\\\""), text.text.indices.map { raw.substring(text.start(it), text.end(it)) })
  }

  @Test
  fun aQuoteIsWrittenWithTheEscapesOfThoseAroundIt() {
    assertEquals("\"", QuotedText.coded('"', ""))
    assertEquals("\\\"", QuotedText.coded('"', "\""))
    assertEquals("\\\\\\\"", QuotedText.coded('"', "\"\""))
    assertEquals("''", QuotedText.coded('\'', "'"))
    assertEquals("\\\"", QuotedText.coded('"', "'\""))
  }
}
