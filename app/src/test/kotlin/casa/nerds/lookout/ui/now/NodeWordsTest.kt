package casa.nerds.lookout.ui.now

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeCondition
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeSpec
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.kube.NodeWrites
import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class NodeWordsTest {
  private val now = Instant.parse("2026-12-24T21:00:00Z")

  private fun said(since: String?, cordoned: Boolean = false, cordonedAt: String = "", services: List<String> = emptyList()): String {
    val node =
      KubeNode(
        NodeMeta(name = "n1", writes = NodeWrites(unschedulable = cordonedAt)),
        NodeSpec(unschedulable = cordoned),
        NodeStatus(conditions = listOf(NodeCondition("DiskPressure", "Unknown", "2026-12-24T01:00:00Z"), NodeCondition("Ready", "Unknown", since))),
      )
    return NodeWords.notReady(AttentionItem.NodeNotReady(node, services), now).en()
  }

  @Test
  fun aNodeThatFellSaysSinceWhen() {
    assertEquals("Node NotReady for 5 min", said("2026-12-24T20:55:00Z"))
    assertEquals("Node NotReady", said(null))
    assertEquals("Node NotReady", said("soon"))
  }

  @Test
  fun aNodeSetAsideBeforeSaysSinceWhenItIsCordoned() {
    assertEquals("Node NotReady for 5 min · cordoned for 25 min", said("2026-12-24T20:55:00Z", cordoned = true, cordonedAt = "2026-12-24T20:35:00Z"))
    assertEquals("the cluster does not date the cordon", "Node NotReady for 5 min · cordoned", said("2026-12-24T20:55:00Z", cordoned = true))
  }

  @Test
  fun itsTalosServicesKeepTheirLine() {
    assertEquals("Node NotReady for 5 min\nTalos services not healthy: etcd, kubelet", said("2026-12-24T20:55:00Z", services = listOf("etcd", "kubelet")))
  }
}
