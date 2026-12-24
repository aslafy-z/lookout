package casa.nerds.lookout.kube

import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.text.en
import casa.nerds.lookout.ui.objects.ObjectLists
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplacedPodTest {

  private val now = Instant.parse("2026-12-22T01:17:00Z")

  private fun pod(name: String, phase: String, owner: String = "ReplicaSet", state: ContainerState, reason: String? = null, message: String? = null) =
    KubePod(
      metadata = PodMeta(name = name, namespace = "shop", labels = mapOf("pod-template-hash" to "7f9"), ownerReferences = listOf(OwnerReference(owner, "web-7f9", controller = true))),
      spec = PodSpec(nodeName = "worker-1"),
      status = PodStatus(phase = phase, reason = reason, message = message, containerStatuses = listOf(ContainerStatus("web", ready = state.running != null, state = state))),
    )

  private val stopped = ContainerState(terminated = StateTerminated("Error", 143, finishedAt = "2026-12-18T21:00:52Z"))
  private val shutdown = pod("web-7f9-old", "Failed", state = stopped, reason = "Terminated", message = "Pod was terminated in response to imminent node shutdown.")
  private val running = pod("web-7f9-new", "Running", state = ContainerState(running = StateRunning()))

  @Test
  fun aPodItsReplicaSetReplacedIsNoTrouble() {
    assertTrue(shutdown.replaced)
    assertNull(shutdown.problem)
    assertNull(PodTrouble.of(shutdown, emptyList()))
    assertEquals(emptyList<AttentionItem>(), Attention.items(listOf(shutdown, running), emptyList(), now))
  }

  @Test
  fun thePodsTileDoesNotCountIt() {
    assertEquals(NowSummary(podsRunning = 1, podsFailing = 0, pods = 1), NowSummary().withPods(listOf(shutdown, running)))
  }

  @Test
  fun itSaysWhyAndWhenItEnded() {
    assertEquals("Stopped by a node shutdown", PodTrouble.ending(shutdown).en())
    assertEquals(Instant.parse("2026-12-18T21:00:52Z"), shutdown.endedAt)
    assertEquals("Evicted by its node", PodTrouble.ending(pod("web", "Failed", state = ContainerState(), reason = "Evicted")).en())
    assertEquals("Ended, replaced by another", PodTrouble.ending(pod("web", "Failed", state = stopped)).en())
  }

  @Test
  fun itComesLastWithNoGlyph() {
    assertNull(ObjectLists.health(shutdown))
    assertEquals(listOf("web-7f9-new", "web-7f9-old"), ObjectLists.pods(listOf(shutdown, running)).map { it.metadata.name })
  }

  @Test
  fun aContainerThatJustCrashedIsStillTrouble() {
    val crashed = pod("web-7f9-a", "Running", state = ContainerState(terminated = StateTerminated("Error", 1)))
    assertFalse(crashed.replaced)
    assertEquals("Error", crashed.problem)
  }

  @Test
  fun aPodOfAJobThatFailedIsStillTrouble() {
    assertEquals("Error", pod("backup-x", "Failed", owner = "Job", state = stopped).problem)
  }

  private fun line(status: String, owner: String = "ReplicaSet", ended: Boolean = false) =
    PodSummary("shop", "web-7f9-old", "worker-1", status, 0, 1, 0, meta = PodMeta(ownerReferences = listOf(OwnerReference(owner, "web-7f9", controller = true))), ended = ended)

  @Test
  fun aLineThatEndedIsLeftOutAndOneThatCrashedIsNot() {
    assertEquals(PodState.DONE, line("Error", ended = true).state)
    assertNull(line("Error", ended = true).asPod().problem)
    assertEquals(PodState.FAIL, line("Error").state)
    assertEquals("Error", line("Error").asPod().problem)
  }

  @Test
  fun anEvictedPodNothingOwnsIsLost() {
    val low = "The node was low on resource: ephemeral-storage."
    val alone = pod("debug", "Failed", state = stopped, reason = "Evicted", message = low).let { it.copy(metadata = it.metadata.copy(ownerReferences = emptyList())) }
    assertEquals("Evicted", alone.problem)
    val item = Attention.items(listOf(alone), emptyList(), now).single() as AttentionItem.FailingWorkload
    assertEquals(WorkloadRef("Pod", "shop", "debug"), item.workload)
    assertEquals(Reason.EVICTED, item.trouble)
    assertEquals("Evicted, nothing brings it back", PodTrouble.words(item.reason, item.restarts).en())
    assertEquals("not how its container ended", PodFailure(null, null, low, hasLog = false), PodFailure.of(alone))
    assertEquals("Evicted by its node", ObjectStates.pod(alone, emptyList(), now).problem?.en())
    val row = PodSummary("shop", "debug", "worker-1", "Evicted", 0, 1, 0)
    assertEquals(PodState.FAIL, row.state)
    assertTrue(row.asPod().lost)
    // A controller of any kind makes another one.
    assertEquals(PodState.DONE, line("Evicted", owner = "DaemonSet").state)
    assertNull(line("Evicted", owner = "Job").asPod().problem)
  }

  @Test
  fun onlyALineThatCouldHaveEndedAsksForItsPhase() {
    for (status in listOf("Error", "OOMKilled", "ContainerStatusUnknown", "NodeAffinity")) assertTrue(status, line(status).mayHaveEnded)
    for (status in listOf("Running", "CrashLoopBackOff", "ImagePullBackOff", "Init:CrashLoopBackOff", "Pending", "Completed", "Evicted", "Terminating")) assertFalse(status, line(status).mayHaveEnded)
    assertFalse(line("Error", owner = "Job").mayHaveEnded)
  }
}
