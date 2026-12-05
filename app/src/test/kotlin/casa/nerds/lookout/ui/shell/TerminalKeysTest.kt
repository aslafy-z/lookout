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
}
