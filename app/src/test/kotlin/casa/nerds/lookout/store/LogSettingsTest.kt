package casa.nerds.lookout.store

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogSettingsTest {
  @Test
  fun linesWrapUntilTheOwnerSaysOtherwise() {
    assertTrue(LogSettings(FakePrefs()).wrap.value)
  }

  @Test
  fun theChoiceHoldsForEveryLogAndAcrossLaunches() {
    val prefs = FakePrefs()
    val settings = LogSettings(prefs)
    settings.setWrap(false)
    assertFalse(settings.wrap.value)
    assertFalse(LogSettings(prefs).wrap.value)
    settings.setWrap(true)
    assertTrue(LogSettings(prefs).wrap.value)
  }
}
