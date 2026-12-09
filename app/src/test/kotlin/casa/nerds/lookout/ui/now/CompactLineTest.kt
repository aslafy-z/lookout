package casa.nerds.lookout.ui.now

import org.junit.Assert.assertEquals
import org.junit.Test

class CompactLineTest {

  @Test
  fun theKindAndTheNamespaceAreLeftToThePage() {
    assertEquals("revision 2 failed", compactLine("Helm release · monitoring · revision 2 failed", "monitoring"))
    assertEquals("96 % full", compactLine("Claim · databases · 96 % full · 18.9 GiB of 19.7 GiB\nMounted by pg-main-1", "databases"))
    assertEquals("OutOfSync", compactLine("Argo CD app · OutOfSync", "argocd"))
  }

  @Test
  fun aPartWithAFigureIsState() {
    assertEquals("1 failed run", compactLine("1 failed run · Error, 10 min ago · CronJob in media", "media"))
    assertEquals("2 firing", compactLine("2 firing · Disk fills in 4 h", ""))
  }

  @Test
  fun aLineOfOnePartIsKept() {
    assertEquals("Not ready", compactLine("Not ready\nkubelet, containerd", ""))
    assertEquals("", compactLine("", ""))
    assertEquals("when all it says is where it is", "Deployment", compactLine("Deployment · media", "media"))
  }
}
