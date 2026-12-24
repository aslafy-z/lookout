package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodTroubleTest {

  private fun pod(
    phase: String = "Pending",
    node: String? = "wasabi",
    waiting: String? = "ContainerCreating",
    running: Boolean = false,
    conditions: List<PodCondition> = listOf(PodCondition("PodScheduled", "True", lastTransitionTime = "2026-12-04T13:00:00Z")),
    reason: String? = null,
    deleted: String? = null,
    grace: Long? = null,
    finalizers: List<String> = emptyList(),
  ) =
    KubePod(
      metadata = PodMeta(name = "db-0", namespace = "media", deletionTimestamp = deleted, deletionGracePeriodSeconds = grace, finalizers = finalizers),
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
  fun aPodStoppedFromOutsideSaysByWhatAndNotHowItsContainersEnded() {
    fun stopped(reason: String, message: String?) = pod(phase = "Failed", waiting = null).let { p -> p.copy(status = p.status.copy(reason = reason, message = message, containerStatuses = listOf(ContainerStatus(name = "main", state = ContainerState(terminated = StateTerminated(exitCode = 137, reason = "Error")))))) }
    fun told(reason: String, message: String?) = stopped(reason, message).let { PodTrouble.stopped(it)?.en() to PodTrouble.of(it, emptyList())?.en() }
    assertEquals("Evicted by its node" to "The node was low on resource: memory.", told("Evicted", "The node was low on resource: memory. "))
    assertEquals("Refused by its node" to "Node didn't have enough resource: cpu", told("OutOfcpu", "Node didn't have enough resource: cpu"))
    assertEquals("Stopped at its deadline", told("DeadlineExceeded", "Pod was active on the node longer than the specified deadline").first)
    assertEquals("SomethingNew" to "SomethingNew", told("SomethingNew", null))
    assertNull("one whose container failed", PodTrouble.stopped(pod(phase = "Failed", waiting = null)))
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
    assertEquals("Readiness probe failed", PodTrouble.of(notReady, listOf(probe))?.en())
  }

  @Test
  fun aPodPastItsGraceNamesTheFinalizersThatHoldIt() {
    val now = Instant.parse("2026-12-04T14:00:00Z")
    val one = pod(phase = "Running", waiting = null, running = true, deleted = "2026-12-04T13:48:30Z", grace = 30, finalizers = listOf("lookout.test/hold"))
    assertEquals("Terminating for 12 min, held by the finalizer lookout.test/hold", PodDeletion.said(one, now)?.en())
    val two = one.copy(metadata = one.metadata.copy(finalizers = listOf("lookout.test/hold", "example.com/backup")))
    assertEquals("Terminating for 12 min, held by the finalizers lookout.test/hold, example.com/backup", PodDeletion.said(two, now)?.en())
    assertEquals("Terminating for 12 min", PodDeletion.said(pod(deleted = "2026-12-04T13:48:30Z", grace = 30), now)?.en())
  }

  @Test
  fun aPodWithinItsGraceIsOnlyTerminating() {
    val now = Instant.parse("2026-12-04T14:00:00Z")
    val stopping = pod(phase = "Running", waiting = null, running = true, deleted = "2026-12-04T14:00:20Z", grace = 30, finalizers = listOf("lookout.test/hold"))
    assertEquals("Terminating for 10 s", PodDeletion.said(stopping, now)?.en())
    assertFalse(PodDeletion.stuck(stopping, now))
    assertNull(PodDeletion.said(pod(), now))
  }

  @Test
  fun aPodWithALongGraceSaysHowLongItMayTake() {
    val stopping = pod(phase = "Running", waiting = null, running = true, deleted = "2026-12-04T14:00:00Z", grace = 1800)
    assertEquals("Terminating for 5 min, given 30 min to stop", PodDeletion.said(stopping, Instant.parse("2026-12-04T13:35:00Z"))?.en())
    assertEquals("Terminating for 31 min", PodDeletion.said(stopping, Instant.parse("2026-12-04T14:01:00Z"))?.en())
  }

  @Test
  fun aPodTheKubeletCannotStopSaysWhy() {
    val now = Instant.parse("2026-12-04T14:00:00Z")
    val stuck = pod(phase = "Running", waiting = null, running = true, deleted = "2026-12-04T13:40:30Z", grace = 30)
    val refusal = warning("FailedKillPod", "error killing pod: failed to \"KillPodSandbox\" for \"1f\": the network plugin does not answer", "2026-12-04T13:58:00Z")
    assertEquals("failed to \"KillPodSandbox\" for \"1f\": the network plugin does not answer", PodDeletion.refused(stuck, listOf(mount, refusal))?.en())
    assertEquals(PodDeletion.refused(stuck, listOf(refusal)), ObjectStates.pod(stuck, listOf(refusal), now).problem)
    assertNull("a warning of before", PodDeletion.refused(stuck, listOf(mount, refusal.copy(lastTimestamp = "2026-12-04T13:30:00Z"))))
    assertNull("not asked to go", PodDeletion.refused(pod(), listOf(refusal)))
  }

  @Test
  fun aPodIsStuckTenMinutesPastItsGraceAsNowSays() {
    val held = pod(phase = "Running", waiting = null, running = true, deleted = "2026-12-04T13:50:00Z", grace = 30, finalizers = listOf("lookout.test/hold"))
    assertFalse(PodDeletion.stuck(held, Instant.parse("2026-12-04T13:59:59Z")))
    assertTrue(PodDeletion.stuck(held, Instant.parse("2026-12-04T14:00:01Z")))
    val now = Instant.parse("2026-12-04T14:00:01Z")
    val listed = Attention.items(listOf(held), emptyList(), now).single() as AttentionItem.StuckDeletion
    // Now and the page count from the same instant: the request, not the end of the grace period.
    assertEquals(PodDeletion.asked(held).toString(), listed.since)
  }

  @Test
  fun aPodAskedToGoHasNoProblemLine() {
    val killed = pod(phase = "Running", waiting = "CrashLoopBackOff", deleted = "2026-12-04T13:59:00Z", grace = 0)
    assertNull(PodTrouble.of(killed, listOf(mount)))
  }
}
