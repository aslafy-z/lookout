package casa.nerds.lookout.store

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WholeFileTest {
  @get:Rule val folder = TemporaryFolder()

  @Test
  fun aFileIsReplacedWholeAndLeavesNothingBeside() {
    val file = File(folder.root, "a.enc")
    file.writeWhole("one".toByteArray())
    file.writeWhole("two".toByteArray())
    assertEquals("two", file.readText())
    assertEquals(listOf("a.enc"), folder.root.list()!!.toList())
  }

  @Test
  fun aWriteCutOffLeavesTheFileAsItWas() {
    val file = File(folder.root, "a.enc")
    file.writeWhole("one".toByteArray())
    // The process ended before the move.
    File(folder.root, "a.enc.new").writeText("tw")
    assertEquals("one", file.readText())
    file.deleteWhole()
    assertFalse(file.exists())
    assertEquals(emptyList<String>(), folder.root.list()!!.toList())
  }

  @Test
  fun aFileThatCannotBeWrittenSaysSo() {
    assertThrows(java.io.IOException::class.java) { File(File(folder.root, "gone"), "a.enc").writeWhole("one".toByteArray()) }
  }
}
