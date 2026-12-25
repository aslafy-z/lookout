package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
  fun aTaintKubernetesPutsByItselfIsTheStateOfTheNode() {
    fun taint(key: String) = said("0/1 nodes are available: 1 node(s) had untolerated taint {node.kubernetes.io/$key: }. preemption: 0/1 nodes are available: 1 Preemption is not helpful for scheduling.")
    assertEquals("0 of 1 node fits: 1 is short of disk", taint("disk-pressure"))
    assertEquals("0 of 1 node fits: 1 is short of memory", taint("memory-pressure"))
    assertEquals("0 of 1 node fits: 1 does not answer", taint("unreachable"))
    assertEquals("0 of 1 node fits: 1 is cordoned", taint("unschedulable"))
    val message = "0/3 nodes are available: 1 node(s) had untolerated taint {node.kubernetes.io/disk-pressure: }, 2 Insufficient cpu."
    assertTrue(Scheduling.waitsFor(message, "DiskPressure"))
    assertFalse(Scheduling.waitsFor(message, "MemoryPressure"))
  }

  @Test
  fun aRuleIsToldOnThePodThatHasIt() {
    assertEquals("0 of 3 nodes fit: 2 run a pod it stays away from, 1 lacks cpu", said("0/3 nodes are available: 1 Insufficient cpu, 2 node(s) didn't match pod anti-affinity rules."))
    assertEquals("0 of 3 nodes fit: 3 run a pod that keeps it away", said("0/3 nodes are available: 3 node(s) didn't satisfy existing pods anti-affinity rules."))
    assertEquals(
      "0 of 5 nodes fit: 3 would break its spread, 2 lack the label it spreads by",
      said("0/5 nodes are available: 2 node(s) didn't match pod topology spread constraints (missing required label), 3 node(s) didn't match pod topology spread constraints. still not schedulable, preemption: 0/5 nodes are available: 5 Preemption is not helpful for scheduling."),
    )
  }

  @Test
  fun aNodeTheAffinityDoesNotNameIsNotAmongThoseItAsksFor() {
    val named = "0/3 nodes are available: 1 Insufficient cpu, 2 node(s) didn't satisfy plugin(s) [NodeAffinity]. preemption: 0/3 nodes are available: 3 Preemption is not helpful for scheduling."
    val picked = "0/3 nodes are available: 3 node(s) didn't match Pod's node affinity/selector."
    assertEquals("0 of 3 nodes fit: 2 are not among those it asks for, 1 lacks cpu", said(named))
    assertEquals("0 of 3 nodes fit: 3 are not among those it asks for", said(picked))
    assertTrue(Scheduling.asksOthers(named) && Scheduling.asksOthers(picked))
    assertFalse(Scheduling.asksOthers("0/3 nodes are available: 3 node(s) didn't match PersistentVolume's node affinity."))
    assertEquals("0 of 3 nodes fit: 3 are not among those it asks for", said("0/3 nodes are available: 3 node(s) didn't satisfy plugin(s) [NodeAffinity VolumeBinding]."))
    assertTrue(Scheduling.asksOthers("0/3 nodes are available: node(s) didn't satisfy plugin(s) [VolumeBinding NodeAffinity] simultaneously."))
    assertFalse(Scheduling.asksOthers("0/3 nodes are available: 1 node(s) didn't satisfy plugin(s) [VolumeBinding], 2 Insufficient cpu."))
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
