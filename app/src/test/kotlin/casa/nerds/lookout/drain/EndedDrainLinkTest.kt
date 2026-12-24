package casa.nerds.lookout.drain

import casa.nerds.lookout.data.ActionNotices
import casa.nerds.lookout.data.EndedDrain
import casa.nerds.lookout.store.StoredCluster
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Where the notification of a drain that ended goes once its sheet is gone. */
class EndedDrainLinkTest {
  private val prod = StoredCluster("f1", "prod", "https://10.0.0.1:6443", null)
  private val lab = StoredCluster("f2", "default", "https://10.0.0.2:6443", null)
  private val edge = StoredCluster("f3", "default", "https://10.0.0.3:6443", null)

  private fun ended(cluster: StoredCluster) = EndedDrain(cluster.key, "worker-1", ActionNotices.done(raw("worker-1 drained")))

  @Test
  fun itOpensTheNodeInItsOwnCluster() {
    assertEquals("lookout://machine/worker-1?cluster=prod", ended(prod).link(listOf(lab, prod)))
  }

  @Test
  fun aContextTwoClustersShareIsToldApartByTheServer() {
    assertEquals("lookout://machine/worker-1?cluster=default&server=10.0.0.3:6443", ended(edge).link(listOf(lab, edge)))
  }

  @Test
  fun aClusterRemovedSinceHasNoPageToOpen() {
    assertNull(ended(prod).link(listOf(lab)))
  }
}
