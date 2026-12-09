package casa.nerds.lookout.ui.components

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every question of the app is a [PaneDialog]: Material's `AlertDialog` called from anywhere else
 * would open across the hinge of a foldable in a book.
 */
class PaneDialogUseTest {

  @Test
  fun noScreenCallsAlertDialogItself() {
    val sources = File("src/main/kotlin").walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
    assertTrue("the sources are found from the module directory", sources.size > 100)
    val bare = Regex("""(?<!\w)AlertDialog\s*\(""")
    val calls =
      sources
        .filterNot { it.invariantSeparatorsPath.endsWith("ui/components/Dialog.kt") }
        .flatMap { file -> file.readLines().withIndex().filter { (_, line) -> bare.containsMatchIn(line.substringBefore("//")) }.map { (i, _) -> "${file.path}:${i + 1}" } }
    assertEquals("AlertDialog outside Dialog.kt", emptyList<String>(), calls)
  }
}
