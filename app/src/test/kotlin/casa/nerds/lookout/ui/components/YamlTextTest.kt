package casa.nerds.lookout.ui.components

import androidx.compose.material3.lightColorScheme
import org.junit.Assert.assertEquals
import org.junit.Test

class YamlTextTest {

  private val scheme = lightColorScheme()
  private val yaml = "kind: Pod\nspec:\n  containers:\n  - name: app\n    image: nginx\n"

  private fun colored(lines: IntRange) = highlightYamlLines(yaml, scheme, lines).spanStyles.map { yaml.substring(it.start, it.end) }

  @Test
  fun `the editor colors the keys and markers of its lines and leaves the values to the text color`() {
    assertEquals(listOf("kind", "spec", "containers", "-", "name", "image"), colored(0..10))
    assertEquals(scheme.onSurfaceVariant, highlightYamlLines(yaml, scheme, 0..0).spanStyles.single().item.color)
  }

  @Test
  fun `only the lines asked for are colored`() {
    assertEquals(listOf("containers", "-", "name"), colored(2..3))
    assertEquals(emptyList<String>(), colored(40..60))
  }

  @Test
  fun `the text is whole whichever lines are colored`() {
    assertEquals(yaml, highlightYamlLines(yaml, scheme, 1..1).text)
  }
}
