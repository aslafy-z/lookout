package casa.nerds.lookout.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class UnlockSubtitleTest {
  @Test
  fun namesWhoTheChangeIsMadeAs() {
    assertEquals("Restart this workload? · shop/web", unlockSubtitle("Restart this workload?", "shop/web"))
    assertEquals("Restart this workload? · shop/web · as alice", unlockSubtitle("Restart this workload?", "shop/web", "as alice"))
    assertEquals("Open a shell · as alice", unlockSubtitle("Open a shell", "", "as alice"))
  }
}
