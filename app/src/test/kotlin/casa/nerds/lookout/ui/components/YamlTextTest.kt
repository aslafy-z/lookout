package casa.nerds.lookout.ui.components

import androidx.compose.material3.lightColorScheme
import org.junit.Assert.assertEquals
import org.junit.Test

class YamlTextTest {

  private val scheme = lightColorScheme()
  private val yaml = "kind: Pod\nspec:\n  containers:\n  - name: app\n    image: nginx\n"

  private fun colored(from: Int, to: Int) = highlightYamlRange(yaml, scheme, from, to).let { a -> a.spanStyles.map { a.text.substring(it.start, it.end) } }

  @Test
  fun `the editor colors the keys and markers and leaves the values to the text color`() {
    assertEquals(listOf("kind", "spec", "containers", "-", "name", "image"), colored(0, yaml.length))
    assertEquals(scheme.onSurfaceVariant, highlightYamlRange(yaml, scheme, 0, 9).spanStyles.single().item.color)
  }

  @Test
  fun `a part holds its characters and the spans within it`() {
    val from = yaml.indexOf("  containers")
    val to = yaml.indexOf("\n    image")
    assertEquals(yaml.substring(from, to), highlightYamlRange(yaml, scheme, from, to).text)
    assertEquals(listOf("containers", "-", "name"), colored(from, to))
  }

  @Test
  fun `a span cut by the edge of a part is cut with it`() {
    assertEquals(listOf("nd"), colored(2, 7))
  }

  @Test
  fun `a part inside a block scalar reads it as text`() {
    val block = "data:\n  run: |\n    key: value\n"
    val from = block.indexOf("    key")
    assertEquals(emptyList<String>(), highlightYamlRange(block, scheme, from, block.length - 1).spanStyles)
  }
}
