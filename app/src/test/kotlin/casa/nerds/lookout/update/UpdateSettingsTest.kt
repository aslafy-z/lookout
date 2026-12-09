package casa.nerds.lookout.update

import casa.nerds.lookout.store.FakePrefs
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSettingsTest {
  private val prefs = FakePrefs()
  private val self = "casa.nerds.lookout"
  private val edge = InstalledBuild("edge-138-e8a2932", 138)

  private fun settings(installed: InstalledBuild = edge, installer: String? = "com.google.android.packageinstaller") = UpdateSettings(prefs, installed, installer, self)

  @Test
  fun aSideloadedReleaseBuildCanUpdateButIsOffUntilTurnedOn() = runTest {
    val s = settings()
    assertTrue(s.available)
    assertFalse(s.enabled.value)
    s.setEnabled(true)
    assertTrue(s.enabled.value)
    assertTrue(settings().enabled.value)
    s.setEnabled(false)
    assertFalse(settings().enabled.value)
  }

  @Test
  fun aStoreInstallNeverUpdatesItselfWhateverWasStored() = runTest {
    prefs.edit().putBoolean("enabled", true).apply()
    val s = settings(installer = "com.android.vending")
    assertFalse(s.sideloaded)
    assertFalse(s.available)
    assertFalse(s.enabled.value)
    s.setEnabled(true)
    assertFalse(s.enabled.value)
  }

  @Test
  fun aLocalBuildFollowsNoChannel() = runTest {
    val s = settings(InstalledBuild("dev", 1), installer = null)
    assertTrue(s.sideloaded)
    assertFalse(s.available)
    s.setEnabled(true)
    assertFalse(s.enabled.value)
    assertEquals(Channel.STABLE, settings(InstalledBuild("1.2.3", 200)).installed.channel)
    assertTrue(settings(InstalledBuild("1.2.3", 200), installer = self).available)
  }

  @Test
  fun onlyABuildLookoutInstalledItselfCountsAsItsOwnUpdate() {
    assertTrue(settings(installer = self).selfInstalled)
    assertFalse(settings(installer = null).selfInstalled)
    assertFalse(settings(installer = "com.android.shell").selfInstalled)
    assertFalse(settings(installer = "com.google.android.packageinstaller").selfInstalled)
    assertFalse(settings(installer = "com.android.vending").selfInstalled)
  }

  @Test
  fun aLocalBuildGivenATestSourceFollowsEdge() {
    assertTrue(settings(InstalledBuild("dev", 1, Channel.EDGE), installer = "com.android.shell").available)
  }

  @Test
  fun aTestSourceIsAnHttpUrl() {
    assertEquals("http://127.0.0.1:8765", UpdateTestSource.parse("http://127.0.0.1:8765/\n"))
    assertEquals("https://example.org/releases", UpdateTestSource.parse("  https://example.org/releases/ "))
    assertNull(UpdateTestSource.parse(""))
    assertNull(UpdateTestSource.parse("file:///sdcard/Download/lookout.apk"))
    assertNull(UpdateTestSource.parse("127.0.0.1:8765"))
  }
}
