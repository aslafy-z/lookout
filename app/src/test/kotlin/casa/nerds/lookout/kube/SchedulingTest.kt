package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Test

class SchedulingTest {

  private fun said(message: String) = Scheduling.said(message).en()

  @Test
  fun eachReasonSaysHowManyNodesItRulesOut() {
    assertEquals(
      "0 of 6 nodes fit: 3 lack gpu.intel.com/i915, 3 have a taint it does not tolerate",
      said("0/6 nodes are available: 3 Insufficient gpu.intel.com/i915, 3 node(s) had untolerated taint(s). preemption: 0/6 nodes are available: 6 Preemption is not helpful for scheduling."),
    )
    assertEquals(
      "0 of 4 nodes fit: 3 lack cpu, 1 has the taint node-role.kubernetes.io/control-plane",
      said("0/4 nodes are available: 1 node(s) had untolerated taint {node-role.kubernetes.io/control-plane: }, 3 Insufficient cpu. no new claims to deallocate, preemption: 0/4 nodes are available: 1 Preemption is not helpful for scheduling, 3 No preemption victims found for incoming pod."),
    )
    assertEquals("0 of 3 nodes fit: 2 are cordoned, 1 has the taint pool=gpu", said("0/3 nodes are available: 1 node(s) had taint {pool: gpu}, that the pod didn't tolerate, 2 node(s) were unschedulable."))
    assertEquals("0 of 1 node fits: 1 cannot reach its volume", said("0/1 nodes are available: 1 node(s) had volume node affinity conflict."))
  }

  @Test
  fun aReasonOfItsOwnKeepsTheSchedulersWords() {
    assertEquals("0 of 6 nodes fit: pod has unbound immediate PersistentVolumeClaims", said("0/6 nodes are available: pod has unbound immediate PersistentVolumeClaims. preemption: 0/6 nodes are available: 6 Preemption is not helpful for scheduling."))
    assertEquals("0 of 2 nodes fit: 2 did not have enough free storage", said("0/2 nodes are available: 2 node(s) did not have enough free storage."))
  }

  @Test
  fun anotherMessageIsGivenAsItCame() {
    for (message in listOf("0/6 nodes are available", "0/6 nodes are available: ", "no nodes available to schedule pods", "running PreBind plugin: timed out")) assertEquals(message, said(message))
  }
}
