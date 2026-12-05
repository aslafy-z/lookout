package casa.nerds.lookout.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeModeTest {
  @Test
  fun autoFollowsThePhone() {
    assertTrue(ThemeMode.AUTO.isDark(systemDark = true))
    assertFalse(ThemeMode.AUTO.isDark(systemDark = false))
  }

  @Test
  fun aChosenThemeIgnoresThePhone() {
    assertFalse(ThemeMode.LIGHT.isDark(systemDark = true))
    assertFalse(ThemeMode.LIGHT.isDark(systemDark = false))
    assertTrue(ThemeMode.DARK.isDark(systemDark = true))
    assertTrue(ThemeMode.DARK.isDark(systemDark = false))
  }

  @Test
  fun everyModeReadsBackFromWhatItStores() {
    assertEquals(listOf("auto", "light", "dark"), ThemeMode.entries.map { it.stored })
    for (mode in ThemeMode.entries) assertEquals(mode, ThemeMode.of(mode.stored))
  }

  @Test
  fun aMissingOrUnknownValueIsAuto() {
    assertEquals(ThemeMode.AUTO, ThemeMode.of(null))
    assertEquals(ThemeMode.AUTO, ThemeMode.of(""))
    assertEquals(ThemeMode.AUTO, ThemeMode.of("sepia"))
  }
}
