package casa.nerds.lookout.ui.objects

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTabTest {
  @Test
  fun aCountedTabIsGrayedOnceReadAndEmpty() {
    assertFalse(PageTab.enabled(0))
  }

  @Test
  fun aCountedTabWithRowsTakesATap() {
    assertTrue(PageTab.enabled(1))
    assertTrue(PageTab.enabled(12))
  }

  @Test
  fun aCountedTabTakesATapWhileItReadsOrWhenItsReadFailed() {
    // Not read yet, or not read at all: nothing says the list is empty.
    assertTrue(PageTab.enabled(null))
  }
}
