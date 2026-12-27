package casa.nerds.lookout.text

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FewTest {

  @Test
  fun aFewNamesThenHowManyMore() {
    val names = listOf("a", "b", "c", "d")
    assertEquals("a, b +2", few(names, 2))
    assertEquals("a, b, c, d", few(names, 4))
    assertEquals("a, b, c, d", few(names, 6))
    assertEquals("a +5", few(names, 1, unnamed = 2))
    assertEquals("counted by its source only", "a, b, c, d +3", few(names, unnamed = 3))
    assertEquals("", few(emptyList(), 3))
  }

  /** Two spellings of the same thing on two pages read as two things. */
  @Test
  fun noTextSpellsItAnotherWay() {
    val strings = File("src/main/res/values/strings.xml").readText()
    assertEquals(emptyList<String>(), Regex("""<string name="([^"]+)">[^<]*%1\${'$'}s and %2\${'$'}d more""").findAll(strings).map { it.groupValues[1] }.toList())
    val files = File("src/main/kotlin/casa/nerds/lookout").walk().filter { it.extension == "kt" }.toList()
    assertTrue("run from the app's folder", files.size > 100)
    assertEquals(emptyList<String>(), files.filter { "joinToString(limit" in it.readText() }.map { it.name })
  }
}
