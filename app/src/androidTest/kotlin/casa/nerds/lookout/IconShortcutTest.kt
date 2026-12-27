package casa.nerds.lookout

import android.content.pm.ShortcutManager
import androidx.test.platform.app.InstrumentationRegistry
import casa.nerds.lookout.navigation.IconShortcut
import casa.nerds.lookout.navigation.Links
import org.junit.Assert.assertEquals
import org.junit.Test

class IconShortcutTest {
  @Test
  fun theLauncherIsGivenALinkForEach() {
    val app = InstrumentationRegistry.getInstrumentation().targetContext
    IconShortcut.publish(app)
    val held = app.getSystemService(ShortcutManager::class.java).dynamicShortcuts.sortedBy { it.rank }
    assertEquals(listOf("Search", "Machines", "Events"), held.map { it.shortLabel.toString() })
    assertEquals(IconShortcut.entries.map { it.target }, held.map { Links.parse(it.intent!!.dataString!!)!!.target })
  }
}
