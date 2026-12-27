package casa.nerds.lookout.ui.now

import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.DiskFill
import casa.nerds.lookout.kube.HeldPods
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeCondition
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeSpec
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.kube.NodeWrites
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class NodeWordsTest {
  private val now = Instant.parse("2026-12-24T21:00:00Z")

  private fun said(since: String?, cordoned: Boolean = false, cordonedAt: String = "", services: List<String> = emptyList(), why: String? = null): String {
    val node =
      KubeNode(
        NodeMeta(name = "n1", writes = NodeWrites(unschedulable = cordonedAt)),
        NodeSpec(unschedulable = cordoned),
        NodeStatus(conditions = listOf(NodeCondition("DiskPressure", "Unknown", "2026-12-24T01:00:00Z"), NodeCondition("Ready", "Unknown", since))),
      )
    return NodeWords.notReady(AttentionItem.NodeNotReady(node, services, talosWhy = why), now).en()
  }

  @Test
  fun aNodeThatFellSaysSinceWhen() {
    assertEquals("Node NotReady for 5 min", said("2026-12-24T20:55:00Z"))
    assertEquals("Node NotReady", said(null))
    assertEquals("Node NotReady", said("soon"))
  }

  @Test
  fun aNodeThatFellSaysWhatItReportedAgainstItself() {
    val conditions = listOf(NodeCondition("Ready", "False", "2026-12-24T20:55:00Z"), NodeCondition("ContainerRuntimeUnhealthy", "True", "2026-12-24T20:50:00Z"))
    val item = AttentionItem.NodeNotReady(KubeNode(NodeMeta(name = "n1"), status = NodeStatus(conditions = conditions)))
    assertEquals("Node NotReady for 5 min\nReports ContainerRuntimeUnhealthy", NodeWords.notReady(item, now).en())
  }

  @Test
  fun aNodeSetAsideBeforeSaysSinceWhenItIsCordoned() {
    assertEquals("Node NotReady for 5 min · cordoned for 25 min", said("2026-12-24T20:55:00Z", cordoned = true, cordonedAt = "2026-12-24T20:35:00Z"))
    assertEquals("the cluster does not date the cordon", "Node NotReady for 5 min · cordoned", said("2026-12-24T20:55:00Z", cordoned = true))
  }

  @Test
  fun theWorkloadsItHoldsAreNamedThoseOfEveryMachineLast() {
    fun held(vararg of: String) = of.map { HeldPods(WorkloadRef(it.substringBefore('/'), "shop", it.substringAfter('/')), listOf("p")) }
    fun said(held: List<HeldPods>) = NodeWords.notReady(AttentionItem.NodeNotReady(KubeNode(NodeMeta(name = "n1")), held = held), now).en()
    assertEquals("Node NotReady\nHolds pods of web", said(held("Deployment/web", "Deployment/web")))
    assertEquals("Node NotReady\nHolds pods of db, web, agent", said(held("DaemonSet/agent", "Deployment/web", "StatefulSet/db")))
    assertEquals("Node NotReady\nHolds pods of api, db, web +2", said(held("DaemonSet/agent", "DaemonSet/logs", "Deployment/web", "StatefulSet/db", "Deployment/api")))
    // A StatefulSet whose pod does not go is told apart, once.
    val db = HeldPods(WorkloadRef("StatefulSet", "shop", "db"), listOf("db-0"), blocked = true)
    assertEquals("Node NotReady\ndb waits for its pod to be deleted\nHolds pods of web", said(held("Deployment/web", "StatefulSet/db") + db))
    val queue = db.copy(workload = WorkloadRef("StatefulSet", "shop", "queue"))
    assertEquals("Node NotReady\ndb, queue wait for their pods to be deleted", said(listOf(queue, db)))
  }

  @Test
  fun whatWaitsForAPersonComesBeforeWhatTheMachineSays() {
    // A row shows three lines.
    val conditions = listOf(NodeCondition("Ready", "False", "2026-12-24T20:55:00Z"), NodeCondition("ContainerRuntimeUnhealthy", "True", "2026-12-24T20:50:00Z"))
    val held = listOf(HeldPods(WorkloadRef("StatefulSet", "shop", "db"), listOf("db-0"), blocked = true), HeldPods(WorkloadRef("Deployment", "shop", "web"), listOf("p")))
    val item = AttentionItem.NodeNotReady(KubeNode(NodeMeta(name = "n1"), status = NodeStatus(conditions = conditions)), listOf("etcd"), held = held)
    assertEquals(
      listOf("Node NotReady for 5 min", "db waits for its pod to be deleted", "Talos services not healthy: etcd", "Reports ContainerRuntimeUnhealthy", "Holds pods of web"),
      NodeWords.notReady(item, now).en().lines(),
    )
  }

  @Test
  fun aMachineShortOfRoomSaysItsOtherProblemsOnTheLineOfItsPressure() {
    val short = AttentionItem.NodePressure("n1", listOf("DiskPressure"), waiting = 2, disk = DiskFill(91, 9L shl 30), problems = listOf("KernelDeadlock"), said = "task umount blocked")
    assertEquals(listOf("Node under DiskPressure · reports KernelDeadlock", "Disk 91 % full · 9Gi left", "2 pods wait for it", "task umount blocked"), PressureWords.lines(short).en().lines())
  }

  @Test
  fun itsTalosServicesKeepTheirLine() {
    assertEquals("Node NotReady for 5 min\nTalos services not healthy: etcd, kubelet", said("2026-12-24T20:55:00Z", services = listOf("etcd", "kubelet")))
    // The one that holds the others says enough: a row has three lines.
    assertEquals("Node NotReady for 5 min\nTalos service etcd: Failed to run", said("2026-12-24T20:55:00Z", services = listOf("etcd", "kubelet"), why = "etcd: Failed to run"))
  }
}
