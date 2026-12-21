package casa.nerds.lookout.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

/** The widget's colors are resources, light and night: each must be the palette token it stands for. */
class WidgetColorsTest {

  private fun colors(dir: String): Map<String, Int> {
    val file = listOf("src/main/res/$dir/colors.xml", "app/src/main/res/$dir/colors.xml").map(::File).first { it.exists() }
    val all = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("color")
    return (0 until all.length).map { all.item(it) as Element }.associate { it.getAttribute("name") to it.textContent.trim().removePrefix("#").toLong(16).toInt() }
  }

  private fun tokens(p: Palette): Map<String, Color> =
    mapOf(
      "widget_background" to p.background,
      "widget_tile" to p.surfaceLow,
      "widget_text" to p.textPrimary,
      "widget_text_secondary" to p.textSecondary,
      "widget_text_tertiary" to p.textTertiary,
      "widget_glyph_warn" to p.glyphWarn,
      "widget_glyph_fail" to p.glyphFail,
      "widget_text_fail" to p.healthFail,
      "widget_glyph_mark" to if (p.dark) p.background else p.surfaceLowest,
    )

  private fun check(dir: String, palette: Palette) {
    val res = colors(dir)
    assertEquals(tokens(palette).keys, res.keys.filter { it.startsWith("widget_") }.toSet())
    for ((name, color) in tokens(palette)) assertEquals("$dir/$name", Integer.toHexString(color.toArgb()), Integer.toHexString(res.getValue(name)))
  }

  @Test
  fun lightIsThePalette() = check("values", LightPalette)

  @Test
  fun nightIsThePalette() = check("values-night", DarkPalette)
}
