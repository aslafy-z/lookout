package casa.nerds.lookout.ui.now

import org.junit.Assert.assertEquals
import org.junit.Test

class CompactLineTest {
  @Test
  fun keepsTheStateAlone() {
    assertEquals("96 % full", compactLine("96 % full · 18.9 GiB of 19.7 GiB\nMounted by pg-main-1"))
    assertEquals("1 failed run", compactLine("1 failed run · Crashed · 10 min ago"))
    assertEquals("Node NotReady", compactLine("Node NotReady\nkubelet, containerd"))
    assertEquals("", compactLine(""))
  }
}
