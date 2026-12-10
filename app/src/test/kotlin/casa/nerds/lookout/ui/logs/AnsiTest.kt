package casa.nerds.lookout.ui.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AnsiTest {
  private val e = "\u001b"

  private fun style(fg: Int = AnsiStyle.NONE, bg: Int = AnsiStyle.NONE, bold: Boolean = false, dim: Boolean = false, italic: Boolean = false, underline: Boolean = false) =
    AnsiStyle(fg, bg, bold, dim, italic, underline)

  /** The runs of [a] as `text:style` pairs, to read a test at a glance. */
  private fun runs(a: AnsiText) = a.runs.map { a.text.substring(it.start, it.end) to it.style }

  @Test
  fun aPlainLineIsTheSameString() {
    val raw = "plain line\twith a tab"
    val a = Ansi.parse(raw)
    assertSame(raw, a.text)
    assertTrue(a.runs.isEmpty())
  }

  @Test
  fun readsTheColoredLoggerExample() {
    val a = Ansi.parse("$e[90m23:27:26$e[0m $e[32mINF$e[0m $e[1mapi/internal/run$e[0m $e[36mcomponent=$e[0mdiscovery")
    assertEquals("23:27:26 INF api/internal/run component=discovery", a.text)
    assertEquals(
      listOf("23:27:26" to style(fg = 8), "INF" to style(fg = 2), "api/internal/run" to style(bold = true), "component=" to style(fg = 6)),
      runs(a),
    )
  }

  @Test
  fun readsEveryAttributeAndItsReset() {
    val a = Ansi.parse("$e[1ma$e[22m $e[2mb$e[22m $e[3mc$e[23m $e[4md$e[24m e")
    assertEquals("a b c d e", a.text)
    assertEquals(listOf("a" to style(bold = true), "b" to style(dim = true), "c" to style(italic = true), "d" to style(underline = true)), runs(a))
  }

  @Test
  fun readsTheSixteenForegroundAndBackgroundColors() {
    for (i in 0..7) {
      assertEquals(style(fg = i), Ansi.parse("$e[${30 + i}mx").runs.single().style)
      assertEquals(style(fg = 8 + i), Ansi.parse("$e[${90 + i}mx").runs.single().style)
      assertEquals(style(bg = i), Ansi.parse("$e[${40 + i}mx").runs.single().style)
      assertEquals(style(bg = 8 + i), Ansi.parse("$e[${100 + i}mx").runs.single().style)
    }
  }

  @Test
  fun stylesNestAndDefaultsResetOnePartOnly() {
    val a = Ansi.parse("$e[1;31mA$e[42mB$e[39mC$e[49mD$e[0mE")
    assertEquals("ABCDE", a.text)
    assertEquals(
      listOf("A" to style(fg = 1, bold = true), "B" to style(fg = 1, bg = 2, bold = true), "C" to style(bg = 2, bold = true), "D" to style(bold = true)),
      runs(a),
    )
  }

  @Test
  fun anEmptyCodeResets() {
    val a = Ansi.parse("$e[31mred$e[mplain$e[31;mplain too")
    assertEquals(listOf("red" to style(fg = 1)), runs(a))
    assertEquals("redplainplain too", a.text)
  }

  @Test
  fun aStyleWithNoTextAfterItAddsNoRun() {
    val a = Ansi.parse("text$e[31m")
    assertEquals("text", a.text)
    assertTrue(a.runs.isEmpty())
  }

  @Test
  fun neighboursOfOneStyleMakeOneRun() {
    val a = Ansi.parse("$e[32mab$e[32mcd$e[0m")
    assertEquals(listOf("abcd" to style(fg = 2)), runs(a))
  }

  @Test
  fun maps256ColorsToTheNearestOfTheSixteen() {
    assertEquals(style(fg = 3), Ansi.parse("$e[38;5;3mx").runs.single().style)
    assertEquals(style(fg = 10), Ansi.parse("$e[38;5;10mx").runs.single().style)
    // 196 is pure red, 208 orange (read as yellow), 21 pure blue, 51 cyan, 201 magenta, 46 green.
    assertEquals(1, Ansi.parse("$e[38;5;196mx").runs.single().style.fg)
    assertEquals(3, Ansi.parse("$e[38;5;208mx").runs.single().style.fg)
    assertEquals(4, Ansi.parse("$e[38;5;21mx").runs.single().style.fg)
    assertEquals(6, Ansi.parse("$e[38;5;51mx").runs.single().style.fg)
    assertEquals(5, Ansi.parse("$e[38;5;201mx").runs.single().style.fg)
    assertEquals(2, Ansi.parse("$e[38;5;46mx").runs.single().style.fg)
    // The gray ramp: a dark gray is the faint text, a light one the plain text, near white the strongest.
    assertEquals(8, Ansi.parse("$e[38;5;240mx").runs.single().style.fg)
    assertEquals(7, Ansi.parse("$e[38;5;250mx").runs.single().style.fg)
    assertEquals(15, Ansi.parse("$e[38;5;255mx").runs.single().style.fg)
    assertEquals(style(bg = 1), Ansi.parse("$e[48;5;160mx").runs.single().style)
  }

  @Test
  fun mapsRgbColorsToTheNearestOfTheSixteen() {
    assertEquals(1, Ansi.parse("$e[38;2;220;40;30mx").runs.single().style.fg)
    assertEquals(3, Ansi.parse("$e[38;2;255;165;0mx").runs.single().style.fg)
    assertEquals(2, Ansi.parse("$e[38;2;40;200;60mx").runs.single().style.fg)
    assertEquals(4, Ansi.parse("$e[38;2;40;80;230mx").runs.single().style.fg)
    assertEquals(8, Ansi.parse("$e[38;2;100;100;100mx").runs.single().style.fg)
    // Pink is a magenta, not the fail red.
    assertEquals(13, Ansi.parse("$e[38;2;255;105;180mx").runs.single().style.fg)
    // The colon form, with and without the color space id, and a background.
    assertEquals(2, Ansi.parse("$e[38:2::40:200:60mx").runs.single().style.fg)
    assertEquals(2, Ansi.parse("$e[38:2:40:200:60mx").runs.single().style.fg)
    assertEquals(2, Ansi.parse("$e[38:5:2mx").runs.single().style.fg)
    assertEquals(style(bg = 4), Ansi.parse("$e[48;2;40;80;230mx").runs.single().style)
    // What follows an extended color is read on.
    assertEquals(style(fg = 2, bold = true), Ansi.parse("$e[38;2;40;200;60;1mx").runs.single().style)
  }

  @Test
  fun aBrokenExtendedColorDoesNotThrow() {
    for (code in listOf("38", "38;5", "38;2;1", "38;5;999", "38;9;1", "48:2", "4:")) assertEquals("x", Ansi.parse("$e[${code}mx").text)
  }

  @Test
  fun stripsCursorAndEraseSequences() {
    assertEquals("progress done", Ansi.parse("$e[2K$e[1Gprogress$e[0K done$e[?25h").text)
    assertEquals("ab", Ansi.parse("$e[2Ja$e[10;20Hb").text)
    assertEquals("ab", Ansi.parse("${e}7a${e}8b$e(B").text)
  }

  @Test
  fun keepsTheTextOfALinkAndDropsItsAddress() {
    val bel = "\u0007"
    val st = "$e\\"
    assertEquals("see the docs now", Ansi.parse("see $e]8;;https://example.com${st}the docs$e]8;;$st now").text)
    assertEquals("title gone", Ansi.parse("$e]0;my title${bel}title gone").text)
    val styled = Ansi.parse("$e]8;id=1;https://example.com$bel$e[4mlink$e[24m$e]8;;$bel")
    assertEquals(listOf("link" to style(underline = true)), runs(styled))
  }

  @Test
  fun anUnterminatedSequenceLeavesNoCode() {
    assertEquals("text", Ansi.parse("text$e[31").text)
    assertEquals("text", Ansi.parse("text$e").text)
    assertEquals("text", Ansi.parse("text$e[").text)
    // A title never closed runs to the end of the line, as in a terminal.
    assertEquals("text", Ansi.parse("text$e]0;title").text)
    // A sequence cut by a character it cannot hold ends there; the character stays.
    assertEquals("a b", Ansi.parse("a$e[3\u0000 b").text.replace("\u0000", ""))
  }

  @Test
  fun stripsStrayControlCharacters() {
    assertEquals("line", Ansi.parse("line\r").text)
    assertEquals("ab", Ansi.parse("a\rb").text)
    assertEquals("ab", Ansi.parse("a\u0007\u0008b\u007f").text)
    assertEquals("a\tb", Ansi.parse("a\tb").text)
  }

  @Test
  fun readsEightBitIntroducers() {
    val a = Ansi.parse("\u009b31mred\u009b0m \u009d0;title\u0007x")
    assertEquals("red x", a.text)
    assertEquals(listOf("red" to style(fg = 1)), runs(a))
  }

  @Test
  fun readsTheBareFormWhenTheEscapeByteWasLost() {
    val a = Ansi.parse("[90m23:27:26[0m [32mINF[0m started")
    assertEquals("23:27:26 INF started", a.text)
    assertEquals(listOf("23:27:26" to style(fg = 8), "INF" to style(fg = 2)), runs(a))
  }

  @Test
  fun leavesBracketsAloneWithoutABareReset() {
    // Without a bare reset in the line, `[5m` is text: a duration, an index, a level.
    assertEquals("took [5m] and [1m3s]", Ansi.parse("took [5m] and [1m3s]").text)
    // With a real escape in the line, a bare form is text too.
    assertEquals("[31mx[0m y", Ansi.parse("[31mx[0m $e[1my").text)
  }

  @Test
  fun aBareCodeBeforeABracketIsText() {
    val a = Ansi.parse("[32mINFO[0m retry in [5m] then [1m]")
    assertEquals("INFO retry in [5m] then [1m]", a.text)
    assertEquals(listOf("INFO" to style(fg = 2)), runs(a))
    // A level in brackets: the reset before `]` closes it.
    val level = Ansi.parse("[[32mINFO[0m] started")
    assertEquals("[INFO] started", level.text)
    assertEquals(listOf("INFO" to style(fg = 2)), runs(level))
  }

  @Test
  fun anEscapeWrittenAsTextIsNotABareCode() {
    for (written in listOf("\\u001b", "\\u001B", "\\x1b", "\\033", "\\e")) {
      val raw = "{\"level\":\"$written[31merror$written[0m\"}"
      assertEquals(raw, Ansi.parse(raw).text)
    }
  }

  @Test
  fun dropMovesTheRunsWithTheText() {
    val a = Ansi.parse("prefix $e[31mred$e[0m tail").drop(7)
    assertEquals("red tail", a.text)
    assertEquals(listOf("red" to style(fg = 1)), runs(a))
    val cut = Ansi.parse("$e[31mredred$e[0m").drop(3)
    assertEquals(listOf("red" to style(fg = 1)), runs(cut))
  }

  @Test
  fun afterMovesTheRunsPastAPrefix() {
    val a = Ansi.parse("$e[31mred$e[0m").after("kern.err  ")
    assertEquals("kern.err  red", a.text)
    assertEquals(listOf("red" to style(fg = 1)), runs(a))
  }

  @Test
  fun stripKeepsOnlyTheText() {
    assertEquals("ok", Ansi.strip("$e[32mok$e[0m"))
    val plain = "plain"
    assertSame(plain, Ansi.strip(plain))
  }
}
