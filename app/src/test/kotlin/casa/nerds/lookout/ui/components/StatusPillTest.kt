package casa.nerds.lookout.ui.components

import casa.nerds.lookout.ui.theme.DarkColors
import casa.nerds.lookout.ui.theme.DarkScheme
import casa.nerds.lookout.ui.theme.LightColors
import casa.nerds.lookout.ui.theme.LightScheme
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusPillTest {
  @Test
  fun aBrokenPillIsGrayUnderNeutralWords() {
    for ((s, c) in listOf(LightScheme to LightColors, DarkScheme to DarkColors)) {
      assertEquals(s.surfaceContainerHigh to s.onSurface, pillColors(Health.FAIL, s, c))
    }
  }

  @Test
  fun everyOtherPillKeepsItsColors() {
    for ((s, c) in listOf(LightScheme to LightColors, DarkScheme to DarkColors)) {
      assertEquals(s.surfaceContainerHigh to s.onSurfaceVariant, pillColors(Health.OK, s, c))
      assertEquals(s.surfaceContainerHigh to s.onSurfaceVariant, pillColors(null, s, c))
      // No amber fill: an amber pill beside a red one never reads louder.
      assertEquals(s.surfaceContainerHigh to s.onSurfaceVariant, pillColors(Health.WARN, s, c))
      assertEquals(s.surfaceContainerHigh to c.textTertiary, pillColors(Health.PENDING, s, c))
    }
  }
}
