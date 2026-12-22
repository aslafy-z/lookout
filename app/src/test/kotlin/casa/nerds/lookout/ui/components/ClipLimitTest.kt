package casa.nerds.lookout.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipLimitTest {

  @Test
  fun aTextOverHalfABinderBufferIsNotCopied() {
    assertTrue(ClipLimit.fits("a".repeat(ClipLimit.CHARACTERS)))
    assertFalse(ClipLimit.fits("a".repeat(ClipLimit.CHARACTERS + 1)))
    // Two bytes a character leave the other half of the buffer to what else the app sends.
    assertTrue(ClipLimit.CHARACTERS * 2 <= 1024 * 1024 / 2)
  }
}
