package casa.nerds.lookout.kube

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionTest {

  private val now = Instant.parse("2026-12-04T14:06:00Z")

  private fun pod(
    name: String,
    rs: String? = "immich-ml-7f9c",
    hash: String? = "7f9c",
    waiting: String? = null,
    restarts: Int = 0,
    unschedulable: Boolean = false,
    created: String = "2026-12-04T13:00:00Z",
  ) =
    KubePod(
      metadata =
        PodMeta(
          name = name,
          namespace = "media",
          labels = listOfNotNull(hash?.let { "pod-template-hash" to it }).toMap(),
          ownerReferences = listOfNotNull(rs?.let { OwnerReference(kind = "ReplicaSet", name = it, controller = true) }),
          creationTimestamp = created,
        ),
      status =
        PodStatus(
          phase = if (unschedulable) "Pending" else "Running",
          conditions = if (unschedulable) listOf(PodCondition("PodScheduled", "False", "Unschedulable", "0/6 nodes are available")) else emptyList(),
          containerStatuses =
            listOf(ContainerStatus(name = "main", restartCount = restarts, state = ContainerState(waiting = waiting?.let { StateWaiting(it) }))),
        ),
    )

  @Test
  fun groupsCrashingPodsUnderTheirDeployment() {
    val items =
      Attention.items(
        listOf(pod("a", waiting = "CrashLoopBackOff", restarts = 4), pod("b", waiting = "CrashLoopBackOff", restarts = 3), pod("c")),
        emptyList(),
        now,
      )
    val item = items.single() as AttentionItem.FailingWorkload
    assertEquals(WorkloadRef("Deployment", "media", "immich-ml"), item.workload)
    assertEquals(7, item.restarts)
    assertEquals(listOf("a", "b"), item.pods.map { it.metadata.name })
  }

  @Test
  fun ignoresPodsPendingForLessThanTheGrace() {
    val fresh = pod("p", rs = null, hash = null, unschedulable = true, created = "2026-12-04T14:05:30Z")
    val old = pod("q", rs = null, hash = null, unschedulable = true, created = "2026-12-04T13:00:00Z")
    val items = Attention.items(listOf(fresh, old), emptyList(), now)
    assertEquals(listOf(WorkloadRef("Pod", "media", "q")), items.map { (it as AttentionItem.Unschedulable).workload })
  }

  @Test
  fun failuresComeBeforeNodesAndScheduling() {
    val node = KubeNode(NodeMeta("wasabi"), status = NodeStatus(conditions = listOf(NodeCondition("Ready", "Unknown"))))
    val items =
      Attention.items(listOf(pod("q", rs = null, hash = null, unschedulable = true), pod("a", waiting = "ImagePullBackOff")), listOf(node), now)
    assertTrue(items[0] is AttentionItem.FailingWorkload)
    assertTrue(items[1] is AttentionItem.NodeNotReady)
    assertTrue(items[2] is AttentionItem.Unschedulable)
  }

  @Test
  fun aFinishedErrorCountsAsFailing() {
    val p =
      pod("j", rs = null, hash = null).let {
        it.copy(status = it.status.copy(containerStatuses = listOf(ContainerStatus("main", state = ContainerState(terminated = StateTerminated("Error", 1))))))
      }
    assertEquals("Error", p.problem)
  }
}
