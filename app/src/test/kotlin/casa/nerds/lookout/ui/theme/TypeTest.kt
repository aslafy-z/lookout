package casa.nerds.lookout.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Test

class TypeTest {
  @Test
  fun noStyleJoinsSigns() {
    val styles = Typography.run { listOf(displayLarge, headlineLarge, headlineSmall, titleLarge, titleMedium, titleSmall, bodyLarge, bodyMedium, bodySmall, labelLarge, labelMedium, labelSmall, welcome, number) }
    assertTrue(styles.all { NO_LIGATURES in it.fontFeatureSettings.orEmpty() })
  }
}
