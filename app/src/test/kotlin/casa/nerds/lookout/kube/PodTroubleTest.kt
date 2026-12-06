package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PodTroubleTest {

  private fun pod(
    phase: String = "Pending",
    node: String? = "wasabi",
    waiting: String? = "ContainerCreating",
    running: Boolean = false,
    conditions: List<PodCondition> = listOf(PodCondition("PodScheduled", "True", lastTransitionTime = "2026-12-04T13:00:00Z")),
    reason: String? = null,
  ) =
    KubePod(
      metadata = PodMeta(name = "db-0", namespace = "media"),
      spec = PodSpec(nodeName = node),
      status =
        PodStatus(
          phase = phase,
          reason = reason,
          conditions = conditions,
          containerStatuses = listOf(ContainerStatus(name = "main", state = ContainerState(waiting = waiting?.let { StateWaiting(it) }, running = if (running) StateRunning() else null))),
        ),
    )

  private fun warning(reason: String, message: String, at: String) =
    KubeEvent(ObjectMeta(name = "db-0.$reason"), ObjectReference(kind = "Pod", name = "db-0", namespace = "media"), reason, message, "Warning", lastTimestamp = at)

  private val mount = warning("FailedMount", "MountVolume.SetUp failed for volume \"config\": configmap \"missing\" not found", "2026-12-04T13:05:00Z")

  @Test
  fun aPodThatDoesNotStartSaysItsLastWarning() {
    val attach = warning("FailedAttachVolume", "volume is attached to another node", "2026-12-04T13:02:00Z")
    assertEquals("FailedMount: MountVolume.SetUp failed for volume \"config\": configmap \"missing\" not found", PodTrouble.of(pod(), listOf(attach, mount))?.en())
  }

  @Test
  fun aWarningFromBeforeThePodGotItsNodeIsLeftOut() {
    val unplaced = warning("FailedScheduling", "0/6 nodes are available", "2026-12-04T12:59:00Z")
    assertNull(PodTrouble.of(pod(), listOf(unplaced)))
    assertEquals(mount.reason + ": " + mount.message, PodTrouble.of(pod(), listOf(unplaced, mount))?.en())
  }

  @Test
  fun aFailingContainerSaysItsReasonAlone() {
    assertEquals("CrashLoopBackOff", PodTrouble.of(pod(phase = "Running", waiting = "CrashLoopBackOff"), listOf(mount))?.en())
    assertEquals("Evicted", PodTrouble.of(pod(phase = "Failed", waiting = null, reason = "Evicted"), listOf(mount))?.en())
  }

  @Test
  fun aPodWithoutANodeSaysWhatTheSchedulerSaid() {
    val unschedulable = pod(node = null, waiting = null, conditions = listOf(PodCondition("PodScheduled", "False", "Unschedulable", "0/6 nodes are available")))
    assertEquals("0/6 nodes are available", PodTrouble.of(unschedulable, emptyList())?.en())
  }

  @Test
  fun aRunningPodSaysAWarningOnlyWhileItIsNotReady() {
    val probe = warning("Unhealthy", "Readiness probe failed", "2026-12-04T13:30:00Z")
    val ready = PodCondition("Ready", "True", lastTransitionTime = "2026-12-04T13:01:00Z")
    val scheduled = PodCondition("PodScheduled", "True", lastTransitionTime = "2026-12-04T13:00:00Z")
    assertNull(PodTrouble.of(pod(phase = "Running", waiting = null, running = true, conditions = listOf(scheduled, ready)), listOf(probe)))
    val notReady = pod(phase = "Running", waiting = null, running = true, conditions = listOf(scheduled, ready.copy(status = "False", lastTransitionTime = "2026-12-04T13:29:00Z")))
    assertEquals("Unhealthy: Readiness probe failed", PodTrouble.of(notReady, listOf(probe))?.en())
  }
}
