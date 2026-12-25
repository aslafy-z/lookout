package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class UnlockSubtitleTest {
  @Test
  fun namesWhoTheChangeIsMadeAs() {
    assertEquals("Restart web · shop", unlockSubtitle("Restart web", "shop"))
    assertEquals("Restart web · shop · as alice", unlockSubtitle("Restart web", "shop", "as alice"))
    assertEquals("Open a shell · as alice", unlockSubtitle("Open a shell", "", "as alice"))
  }
}
