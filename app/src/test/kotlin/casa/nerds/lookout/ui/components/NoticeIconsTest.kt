package casa.nerds.lookout.ui.components

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** A notice's icons come from one set, Material Icons Round, and the widget's stale clock is the notice's clock. */
class NoticeIconsTest {

  private val drawables = listOf("src/main/res/drawable", "app/src/main/res/drawable").map(::File).first { it.isDirectory }

  private val causes = listOf("denied", "disconnected", "failed", "info", "managed", "partial", "rejected", "stale", "success")

  private fun pathData(file: File): String {
    val paths = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("path")
    assertEquals("${file.name} has one path", 1, paths.length)
    return (paths.item(0) as Element).getAttribute("android:pathData")
  }

  @Test
  fun eachCauseNamesItsRoundSource() {
    for (cause in causes) {
      val file = File(drawables, "ic_notice_$cause.xml")
      val text = file.readText()
      assertTrue("${file.name} names Material Icons Round", text.contains("Material Icons Round \""))
      assertTrue("${file.name} names its source file", text.contains("/materialiconsround/24px.svg"))
      assertTrue("${file.name} keeps the 24-unit viewport", text.contains("android:viewportWidth=\"24\"") && text.contains("android:viewportHeight=\"24\""))
    }
  }

  @Test
  fun theWidgetClockIsTheNoticeClock() {
    val clock = pathData(File(drawables, "ic_notice_stale.xml"))
    for (tone in listOf("caution", "critical")) assertEquals("widget_stale_$tone", clock, pathData(File(drawables, "widget_stale_$tone.xml")))
  }
}
