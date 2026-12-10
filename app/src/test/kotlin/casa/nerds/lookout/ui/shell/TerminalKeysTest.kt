package casa.nerds.lookout.ui.shell

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalKeysTest {

  @Test
  fun ctrlWithALetterIsItsControlCode() {
    assertArrayEquals(byteArrayOf(0x03), TerminalKeys.bytes("c", ctrl = true))
    assertArrayEquals(byteArrayOf(0x03), TerminalKeys.bytes("C", ctrl = true))
    assertArrayEquals(byteArrayOf(0x04), TerminalKeys.bytes("d", ctrl = true))
    assertArrayEquals(byteArrayOf(0x1a), TerminalKeys.bytes("z", ctrl = true))
    assertEquals(0x01, TerminalKeys.control('a'))
    assertEquals(0x1b, TerminalKeys.control('['))
    assertEquals(0x00, TerminalKeys.control('@'))
    assertEquals(0x00, TerminalKeys.control(' '))
    assertEquals(0x7f, TerminalKeys.control('?'))
  }

  @Test
  fun ctrlWithTheSymbolsOfTheRowFollowsXterm() {
    assertArrayEquals(byteArrayOf(0x1c), TerminalKeys.bytes("|", ctrl = true))
    assertArrayEquals(byteArrayOf(0x1c), TerminalKeys.bytes("\\", ctrl = true))
    assertArrayEquals(byteArrayOf(0x1f), TerminalKeys.bytes("/", ctrl = true))
    assertArrayEquals(byteArrayOf(0x1f), TerminalKeys.bytes("-", ctrl = true))
    assertArrayEquals(byteArrayOf(0x1f), TerminalKeys.bytes("_", ctrl = true))
    assertArrayEquals(byteArrayOf(0x1e), TerminalKeys.bytes("~", ctrl = true))
  }

  @Test
  fun ctrlLeavesAloneWhatHasNoControlCode() {
    assertNull(TerminalKeys.control('&'))
    assertNull(TerminalKeys.control('`'))
    assertNull(TerminalKeys.control('1'))
    assertArrayEquals("&".toByteArray(), TerminalKeys.bytes("&", ctrl = true))
    assertArrayEquals(byteArrayOf(0x1b), TerminalKeys.bytes(TerminalKeys.ESCAPE.text, ctrl = true))
    assertArrayEquals(byteArrayOf(0x09), TerminalKeys.bytes(TerminalKeys.TAB.text, ctrl = true))
    // Shift+Tab is a sequence of three characters, not one: Ctrl does not touch it.
    assertArrayEquals(byteArrayOf(0x1b, '['.code.toByte(), 'Z'.code.toByte()), TerminalKeys.bytes(TerminalKeys.TAB.held!!, ctrl = true))
  }

  @Test
  fun withoutCtrlAKeySendsItsText() {
    assertArrayEquals(byteArrayOf(0x1b), TerminalKeys.bytes(TerminalKeys.ESCAPE.text, ctrl = false))
    assertArrayEquals("c".toByteArray(), TerminalKeys.bytes("c", ctrl = false))
    assertArrayEquals("é".toByteArray(), TerminalKeys.bytes("é", ctrl = false))
  }

  @Test
  fun theRowHasWhatAPhoneKeyboardLacks() {
    val row = TerminalKeys.ROW
    assertEquals(listOf(TerminalKeys.ESCAPE, TerminalKeys.TAB, ExtraKey.Ctrl), row.take(3))
    assertEquals(Arrow.entries.toSet(), row.filterIsInstance<ExtraKey.Cursor>().map { it.arrow }.toSet())
    val symbols = row.filterIsInstance<ExtraKey.Send>().drop(2)
    assertEquals(listOf("|", "/", "-", "~"), symbols.map { it.text })
    assertEquals(listOf("&", "\\", "_", "`"), symbols.map { it.held })
    assertTrue(row.last() is ExtraKey.Paste)
  }

  @Test
  fun keysThatFitKeepTheirShareOfTheRow() {
    // Three keys of one character and one word key, 1.35 as wide: every label fits.
    val widths = TerminalKeys.widths(400f, listOf(1f, 1f, 1f, 1.35f), listOf(20f, 20f, 20f, 40f))
    listOf(91.954f, 91.954f, 91.954f, 124.138f).forEachIndexed { i, want -> assertEquals(want, widths[i], 0.01f) }
  }

  @Test
  fun aLabelWiderThanItsShareTakesWhatItNeedsFromTheOthers() {
    // At a large font scale "Paste" needs 80 of a row of 200: the other keys share the rest.
    val widths = TerminalKeys.widths(200f, listOf(1f, 1f, 1f, 1.35f), listOf(20f, 20f, 20f, 80f))
    assertEquals(80f, widths[3], 0.01f)
    assertEquals(listOf(40f, 40f, 40f), widths.take(3).map { Math.round(it * 100) / 100f })
    assertEquals(200f, widths.sum(), 0.01f)
  }

  @Test
  fun aKeyThatWouldShrinkUnderItsLabelKeepsItToo() {
    // Two words do not fit their share once one of them took its width: both keep theirs.
    val widths = TerminalKeys.widths(200f, listOf(1f, 1f, 1.35f, 1.35f), listOf(20f, 20f, 70f, 55f))
    assertEquals(70f, widths[2], 0.01f)
    assertEquals(55f, widths[3], 0.01f)
    assertEquals(37.5f, widths[0], 0.01f)
    assertEquals(200f, widths.sum(), 0.01f)
  }

  @Test
  fun labelsThatCannotAllFitShareTheRowByWhatTheyNeed() {
    val widths = TerminalKeys.widths(100f, listOf(1f, 1.35f), listOf(50f, 150f))
    assertEquals(listOf(25f, 75f), widths)
  }
}
