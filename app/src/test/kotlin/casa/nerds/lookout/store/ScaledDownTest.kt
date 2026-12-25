package casa.nerds.lookout.store

import casa.nerds.lookout.kube.WriteAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaledDownTest {
  private val prefs = FakePrefs()

  private fun scale(from: Int, to: Int, name: String = "web") = WriteAction.Scale("Deployment", "shop", name, from, to)

  @Test
  fun aWorkloadTakenToZeroKeepsTheCountItHad() {
    ScaledDown(prefs).sent("lab", scale(3, 0))
    val later = ScaledDown(prefs)
    assertEquals(3, later.before("lab", scale(0, 0)))
    assertNull("another workload", later.before("lab", scale(0, 0, "api")))
    assertNull("another cluster", later.before("prod", scale(0, 0)))
    // Sent again on a workload already at 0: the count it had stays the one before.
    later.sent("lab", scale(0, 0))
    assertEquals(3, later.before("lab", scale(0, 0)))
  }

  @Test
  fun aWorkloadThatRunsAgainKeepsNothing() {
    val store = ScaledDown(prefs)
    store.sent("lab", scale(3, 0))
    store.sent("lab", scale(5, 0, "api"))
    store.sent("lab", scale(0, 1))
    assertNull(store.before("lab", scale(1, 1)))
    assertEquals(5, store.before("lab", scale(0, 0, "api")))
    store.sent("lab", scale(0, 5, "api"))
    assertTrue(prefs.values.isEmpty())
  }

  @Test
  fun aClusterThatIsGoneLeavesNothing() {
    val store = ScaledDown(prefs)
    store.sent("lab", scale(3, 0))
    store.forget(listOf("lab"))
    assertTrue(prefs.values.isEmpty())
  }
}
