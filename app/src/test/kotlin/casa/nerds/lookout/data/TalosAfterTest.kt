package casa.nerds.lookout.data

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeCondition
import casa.nerds.lookout.kube.NodeSpec
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.kube.NodeSystemInfo
import casa.nerds.lookout.talos.TalosNodeInfo
import casa.nerds.lookout.talos.TalosOp
import casa.nerds.lookout.talos.TalosService
import casa.nerds.lookout.text.txt
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TalosAfterTest {
  private val cp3 = "10.5.0.4"

  @Test
  fun aServiceRestartTouchesTheReadsOfItsMachineOnly() {
    val op = TalosOp.ServiceRestart(cp3, "kubelet")
    assertTrue(TalosAfter.touches("talos|node|$cp3", op))
    assertTrue(TalosAfter.touches("talos|health|$cp3", op))
    assertTrue(TalosAfter.touches("machine|info|$cp3", op))
    assertTrue(TalosAfter.touches("talos|res|$cp3|runtime|Service", op))
    assertFalse(TalosAfter.touches("talos|node|10.5.0.5", op))
    assertFalse(TalosAfter.touches("talos|etcd-members|10.5.0.2", op))
    assertFalse(TalosAfter.touches("talos|kubespan-peers", op))
    assertFalse(TalosAfter.touches("ceph-pools|$cp3", op))
  }

  @Test
  fun etcdIsReadAgainAfterWhatTouchesItWhicheverMachineItIsAskedOf() {
    for (op in listOf(TalosOp.ServiceRestart(cp3, "etcd"), TalosOp.Reboot(cp3), TalosOp.ForfeitLeadership(cp3), TalosOp.EtcdDefragment(cp3), TalosOp.EtcdAlarmDisarm(cp3))) {
      assertTrue(TalosAfter.touches("talos|etcd-members|10.5.0.2", op))
      assertTrue(TalosAfter.touches("talos|etcd-alarms|null", op))
      assertTrue(TalosAfter.touches("etcd|10.5.0.2", op))
    }
    assertTrue(TalosAfter.touches("talos|kubespan-peers", TalosOp.Reboot(cp3)))
    assertFalse(TalosAfter.touches("talos|kubespan-peers", TalosOp.ServiceRestart(cp3, "etcd")))
  }

  @Test
  fun whatIsAskedOfEtcdIsOverWhenTheMachineAnswers() {
    for (op in listOf(TalosOp.ForfeitLeadership(cp3), TalosOp.EtcdDefragment(cp3), TalosOp.EtcdAlarmDisarm(cp3))) assertFalse(TalosAfter.lasts(op))
    assertTrue(TalosAfter.lasts(TalosOp.Reboot(cp3)))
  }

  @Test
  fun theEndpointIsAMachineOfItsOwn() {
    assertTrue(TalosAfter.ofMachine("talos|node|null", null))
    assertFalse(TalosAfter.ofMachine("talos|node|$cp3", null))
  }

  @Test
  fun aRestartedServiceSettlesOnceItRunsWithoutAFailingCheck() {
    val op = TalosOp.ServiceRestart(cp3, "etcd")
    assertFalse(TalosAfter.settled(op, null))
    assertFalse(TalosAfter.settled(op, info(TalosService("etcd", "Preparing", null, ""))))
    assertFalse(TalosAfter.settled(op, info(TalosService("etcd", "Running", false, "context deadline exceeded"))))
    assertTrue(TalosAfter.settled(op, info(TalosService("etcd", "Running", true, ""))))
  }

  @Test
  fun aRebootedMachineSettlesOnceEveryServiceIs() {
    val op = TalosOp.Reboot(cp3)
    assertFalse(TalosAfter.settled(op, null))
    assertFalse(TalosAfter.settled(op, info(TalosService("etcd", "Running", true, ""), TalosService("kubelet", "Waiting", null, ""))))
    assertTrue(TalosAfter.settled(op, info(TalosService("etcd", "Running", true, ""), TalosService("kubelet", "Running", true, ""))))
  }

  @Test
  fun aRestartedServiceIsFollowedUntilItRunsAgain() = runTest {
    val answers = ArrayDeque<TalosNodeInfo?>(listOf(info(TalosService("etcd", "Preparing", null, "")), info(TalosService("etcd", "Running", false, "")), info(TalosService("etcd", "Running", true, ""))))
    val f = follow(answers)
    f.follows.after(TalosOp.ServiceRestart(cp3, "etcd"))
    runCurrent()
    assertEquals(1, f.listed)
    assertEquals(0, f.machineReads)
    advanceTimeBy(TalosAfter.limit(TalosOp.Reboot(cp3)))
    assertEquals(3, f.machineReads)
    // At once, at each of the three steps, and once more at the end.
    assertEquals(5, f.listed)
  }

  @Test
  fun aRebootIsFollowedThroughTheSilenceUntilTheMachineIsBack() = runTest {
    val running = info(TalosService("kubelet", "Running", true, ""))
    val answers = ArrayDeque(listOf(running, null, null, info(TalosService("kubelet", "Waiting", null, "")), running, running))
    val f = follow(answers)
    f.follows.after(TalosOp.Reboot(cp3))
    advanceTimeBy(TalosAfter.limit(TalosOp.Reboot(cp3)))
    // Settled at first, which a reboot does not end on, then silent, then back.
    assertEquals(5, f.machineReads)
    assertEquals(Followed(Followed.End.SETTLED, Duration.ofMillis(5 * TalosAfter.STEP)), f.follows.end(cp3))
  }

  @Test
  fun aRebootedMachineIsBackOnceItsNodeIsReady() = runTest {
    val running = info(TalosService("kubelet", "Running", true, ""))
    // As it was before the reboot, still Ready from then, not Ready, not read, then back on a new boot.
    val before = node(ready = true, boot = "a")
    val nodes = ArrayDeque(listOf(before, before, node(ready = false, boot = "a"), Loaded<KubeNode>(error = ReadFailure.of(IllegalStateException("unavailable"))), node(ready = true, cordoned = true, boot = "b")))
    val f = follow(ArrayDeque(listOf(running, null)), { nodes.removeFirst() }) { running }
    f.follows.after(TalosOp.Reboot(cp3))
    advanceTimeBy(TalosAfter.limit(TalosOp.Reboot(cp3)))
    // Once Talos has settled after its silence, its Node is asked for until it is Ready again.
    assertEquals(Followed(Followed.End.SETTLED, Duration.ofMillis(6 * TalosAfter.STEP), cordoned = true), f.follows.end(cp3))
  }

  @Test
  fun aMachineWhoseNodeStaysNotReadyHasNotSettled() = runTest {
    val f = follow(ArrayDeque(listOf(null)), { node(ready = false) }) { info(TalosService("kubelet", "Running", true, "")) }
    f.follows.after(TalosOp.Reboot(cp3))
    advanceTimeBy(TalosAfter.limit(TalosOp.Reboot(cp3)) + TalosAfter.STEP)
    assertEquals(Followed.End.LATE, f.follows.end(cp3)?.end)
  }

  @Test
  fun aRebootThatDoesNotEndWellIsTold() = runTest {
    val reboot = TalosOp.Reboot(cp3)
    val past = TalosAfter.limit(reboot) + TalosAfter.STEP
    val silent = follow(ArrayDeque())
    silent.follows.after(reboot)
    advanceTimeBy(past)
    assertEquals(Followed.End.LATE, silent.follows.end(cp3)?.end)

    val still = follow(ArrayDeque()) { info(TalosService("kubelet", "Running", true, "")) }
    still.follows.after(reboot)
    advanceTimeBy(past)
    assertEquals(Followed.End.UNMOVED, still.follows.end(cp3)?.end)
  }

  @Test
  fun aServiceThatRecoversBeforeTheRebootIsNotTheMachineBack() = runTest {
    val sick = info(TalosService("kubelet", "Running", false, ""))
    val well = info(TalosService("kubelet", "Running", true, ""))
    val f = follow(ArrayDeque(listOf(sick, well, well, null, null, well)))
    f.follows.after(TalosOp.Reboot(cp3))
    advanceTimeBy(TalosAfter.limit(TalosOp.Reboot(cp3)))
    assertEquals(Followed(Followed.End.SETTLED, Duration.ofMillis(6 * TalosAfter.STEP)), f.follows.end(cp3))
  }

  @Test
  fun aFollowEndedByANewerChangeTellsNothing() = runTest {
    val f = follow(ArrayDeque()) { info(TalosService("kubelet", "Running", false, "")) }
    assertNull(f.follows.end(cp3))
    f.follows.after(TalosOp.ServiceRestart(cp3, "kubelet"))
    val first = async { f.follows.end(cp3) }
    runCurrent()
    f.follows.after(TalosOp.ServiceRestart(cp3, "kubelet"))
    assertNull(first.await())
  }

  @Test
  fun theEndNamesTheServiceOrTheMachine() {
    val restart = TalosOp.ServiceRestart(cp3, "kubelet")
    val twelve = Duration.ofSeconds(12)
    assertEquals(ActionNotices.done(txt(R.string.talos_op_runs_again, "kubelet", "12 s")), TalosAfter.told(restart, "cp-3", Followed(Followed.End.SETTLED, twelve)))
    assertEquals(ActionNotices.done(txt(R.string.talos_op_back, "cp-3", "2 min")), TalosAfter.told(TalosOp.Reboot(cp3), "cp-3", Followed(Followed.End.SETTLED, Duration.ofSeconds(140))))
    assertEquals(Tone.CAUTION, TalosAfter.told(restart, "cp-3", Followed(Followed.End.LATE, twelve)).tone)
    val cordoned = TalosAfter.told(TalosOp.Reboot(cp3), "cp-3", Followed(Followed.End.SETTLED, twelve, cordoned = true))
    assertEquals(ActionNotices.unsettled(txt(R.string.talos_op_back_cordoned, "cp-3", "12 s")), cordoned)
  }

  @Test
  fun aMachineThatDoesNotSettleIsFollowedNoLongerThanTheLimit() = runTest {
    val f = follow(ArrayDeque()) { info(TalosService("kubelet", "Running", false, "")) }
    f.follows.after(TalosOp.ServiceRestart(cp3, "kubelet"))
    advanceTimeBy(TalosAfter.limit(TalosOp.ServiceRestart(cp3, "kubelet")) + 10 * TalosAfter.STEP)
    assertEquals((TalosAfter.limit(TalosOp.ServiceRestart(cp3, "kubelet")) / TalosAfter.STEP).toInt(), f.machineReads)
  }

  @Test
  fun aNewChangeToTheMachineEndsTheFollowOfTheOneBefore() = runTest {
    val f = follow(ArrayDeque()) { info(TalosService("kubelet", "Running", false, "")) }
    f.follows.after(TalosOp.ServiceRestart(cp3, "kubelet"))
    advanceTimeBy(TalosAfter.STEP * 2 + 1)
    f.follows.after(TalosOp.ServiceRestart(cp3, "kubelet"))
    advanceTimeBy(TalosAfter.STEP * 2 + 1)
    // Two reads of each follow, not four of the first and two of the second.
    assertEquals(4, f.machineReads)
  }

  @Test
  fun aMachineRebootsForAsLongAsItIsFollowed() = runTest {
    val running = info(TalosService("kubelet", "Running", true, ""))
    val f = follow(ArrayDeque(listOf(null, null, running)))
    val sent = testScheduler.currentTime
    f.follows.after(TalosOp.Reboot(cp3))
    assertEquals(mapOf(cp3 to sent), f.follows.rebooting.value)
    advanceTimeBy(TalosAfter.STEP * 2 + 1)
    assertEquals(mapOf(cp3 to sent), f.follows.rebooting.value)
    advanceTimeBy(TalosAfter.STEP)
    assertEquals("it is back", emptyMap<String, Long>(), f.follows.rebooting.value)
  }

  @Test
  fun aMachineThatDoesNotComeBackRebootsNoLonger() = runTest {
    val f = follow(ArrayDeque())
    f.follows.after(TalosOp.Reboot(cp3))
    advanceTimeBy(TalosAfter.limit(TalosOp.Reboot(cp3)) - 1)
    assertEquals(setOf(cp3), f.follows.rebooting.value.keys)
    advanceTimeBy(TalosAfter.STEP + 1)
    assertEquals(emptySet<String>(), f.follows.rebooting.value.keys)
  }

  @Test
  fun onlyARebootMakesAMachineReboot() = runTest {
    val f = follow(ArrayDeque())
    f.follows.after(TalosOp.ServiceRestart("10.5.0.5", "kubelet"))
    f.follows.after(TalosOp.Reboot(cp3))
    runCurrent()
    val first = f.follows.rebooting.value
    assertEquals(setOf(cp3), first.keys)
    // Sent again: the follow of the first is over, the machine still reboots.
    advanceTimeBy(TalosAfter.STEP)
    f.follows.after(TalosOp.Reboot(cp3))
    runCurrent()
    assertEquals(mapOf(cp3 to first.getValue(cp3) + TalosAfter.STEP), f.follows.rebooting.value)
  }

  private class Follow(val follows: TalosFollows) {
    var machineReads = 0

    /** How many times the reads the change touches were listed: at once, at each step, at the end. */
    var listed = 0
  }

  private fun TestScope.follow(answers: ArrayDeque<TalosNodeInfo?>, node: () -> Loaded<KubeNode>? = { null }, otherwise: () -> TalosNodeInfo? = { null }): Follow {
    lateinit var f: Follow
    val machine =
      Resource(backgroundScope, FetchQueue()) {
        f.machineReads++
        // A machine that does not answer fails its read.
        (if (answers.isEmpty()) otherwise() else answers.removeFirst()) ?: error("unavailable")
      }
    val etcd = Resource(backgroundScope, FetchQueue()) { "members" }
    f =
      Follow(
        TalosFollows(
          backgroundScope,
          {
            f.listed++
            listOf(machine, etcd)
          },
          { machine },
          { node() },
          clock = { testScheduler.currentTime },
        )
      )
    return f
  }

  private fun node(ready: Boolean, cordoned: Boolean = false, boot: String = "") =
    Loaded(KubeNode(spec = NodeSpec(unschedulable = cordoned), status = NodeStatus(conditions = listOf(NodeCondition(type = "Ready", status = if (ready) "True" else "Unknown")), nodeInfo = NodeSystemInfo(bootID = boot))))

  private fun info(vararg services: TalosService) = TalosNodeInfo("cp-3", "v1.14.0", "amd64", "container", runsEtcd = true, services = services.toList())
}
