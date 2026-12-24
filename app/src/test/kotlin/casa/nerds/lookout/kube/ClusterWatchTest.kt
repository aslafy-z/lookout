package casa.nerds.lookout.kube

import org.junit.Assert.assertEquals
import org.junit.Test

class ClusterWatchTest {
  @Test
  fun theItemsStandInTheSameOrderWhicheverListAnsweredFirst() {
    val told = ClusterWatch.entries.associateWith { listOf<AttentionItem>(AttentionItem.StuckNamespace(it.name, "2026-12-24T10:00:00Z", null)) }
    val late = told.entries.reversed().associate { it.key to it.value }
    assertEquals(ClusterWatch.entries.map { it.name }, ClusterWatch.items(told).map { (it as AttentionItem.StuckNamespace).name })
    assertEquals(ClusterWatch.items(told), ClusterWatch.items(late))
  }
}
