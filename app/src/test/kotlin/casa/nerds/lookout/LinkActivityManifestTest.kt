package casa.nerds.lookout

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Android brings an existing task to the front, and starts nothing, for an intent equal to the
 * one that created the task. Were [LinkActivity] to open the app's task when a link starts the
 * app, the same link sent again later would only show the app as it was.
 */
class LinkActivityManifestTest {

  private val manifest = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").map(::File).first { it.exists() }

  private fun activity(name: String): Element {
    val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(manifest)
    val all = doc.getElementsByTagName("activity")
    return (0 until all.length).map { all.item(it) as Element }.first { it.getAttributeNS(ANDROID, "name") == name }
  }

  @Test
  fun aLinkOpensATaskOfItsOwnNeverTheAppsTask() {
    val link = activity(".LinkActivity")
    // An empty affinity, which getAttributeNS also returns for an attribute that is not there.
    assertTrue(link.hasAttributeNS(ANDROID, "taskAffinity"))
    assertEquals("", link.getAttributeNS(ANDROID, "taskAffinity"))
    assertEquals("true", link.getAttributeNS(ANDROID, "excludeFromRecents"))
  }

  private companion object {
    const val ANDROID = "http://schemas.android.com/apk/res/android"
  }
}
