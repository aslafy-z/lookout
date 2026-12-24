package casa.nerds.lookout.ui.components

import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Tone
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.SharedStore
import casa.nerds.lookout.integrations.StoreCluster
import casa.nerds.lookout.integrations.StoreClusters
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoreNoticeTest {
  private val store = Integration(IntegrationKind.MIMIR, raw("mimir"))
  private val lab = StoreCluster("cluster", "lab")
  private val both = StoreClusters(store.id, listOf(lab, StoreCluster("cluster", "prod")))

  @Test
  fun figuresThatMayBeOfSeveralClustersSaySoWhenTheStoreDidNotTell() {
    val notice = storeNotice(store, null, null, untold = true)
    assertEquals("Mimir did not say which clusters it holds", notice?.title?.en())
    assertEquals("Objects of the same name in another cluster would be added up.", notice?.body?.en())
    assertEquals(Tone.CAUTION, notice?.tone)
    assertEquals(listOf(Fix.RETRY), notice?.fixes)
    // What is held is of a store that was in use before this one.
    assertEquals(notice, storeNotice(store, both.copy(store = "another"), null, untold = true))
  }

  @Test
  fun aStoreNotAskedYetSaysNothing() {
    assertNull(storeNotice(store, null, null, untold = false))
    assertNull(storeNotice(null, null, null, untold = true))
  }

  @Test
  fun aStoreOfSeveralClustersAsksForAPick() {
    assertEquals(listOf(Fix.CLUSTER_SETTINGS), storeNotice(store, both, null, untold = false)?.fixes)
    assertNull(storeNotice(store, both.copy(clusters = listOf(lab)), null, untold = false))
  }

  @Test
  fun oneClusterOrAllOfThemOnPurposeSayNothing() {
    for (untold in listOf(true, false)) {
      assertNull(storeNotice(store.copy(within = lab), both, null, untold))
      assertNull(storeNotice(store, both, SharedStore.EVERY, untold))
    }
  }
}
