package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.integrations.CephOsd
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.ui.components.Health
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every row of a list that tells health has a glyph: the green check for what is as expected. */
class HealthRowsTest {

  @Test
  fun aHelmRowIsADotWhenDeployedOrSupersededAndADiamondWhenFailed() {
    assertEquals(Health.OK, helmHealth("deployed"))
    assertEquals(Health.OK, helmHealth("superseded"))
    assertEquals(Health.FAIL, helmHealth("failed"))
    assertEquals(Health.PENDING, helmHealth("pending-upgrade"))
    assertEquals(Health.WARN, helmHealth("pending-upgrade", stuck = true))
  }

  @Test
  fun anOsdThatIsUpAndInIsADot() {
    fun osd(down: Boolean, why: String?) = CephOsd(0, "worker-1", "ssd", "rook-ceph-osd-0-x", null, down, why?.let(::raw))
    assertEquals(Health.OK, osdHealth(osd(down = false, why = null)))
    assertEquals(Health.WARN, osdHealth(osd(down = false, why = "out")))
    assertEquals(Health.FAIL, osdHealth(osd(down = true, why = "down")))
    assertEquals(Health.WARN, osdHealth(osd(down = false, why = null).copy(fill = 0.86)))
  }
}
