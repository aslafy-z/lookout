package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.ContainerSpec
import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodCondition
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodSpec
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.StateRunning
import casa.nerds.lookout.kube.StateTerminated
import casa.nerds.lookout.kube.StateWaiting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StartWaitTest {

  private val running = ContainerState(running = StateRunning("2026-12-31T15:03:47Z"))
  private val done = ContainerState(terminated = StateTerminated(reason = "Completed", exitCode = 0))

  private fun waiting(reason: String) = ContainerState(waiting = StateWaiting(reason))

  private fun pod(
    plugins: ContainerState,
    ownData: ContainerState,
    app: ContainerState = waiting("PodInitializing"),
    phase: String = "Pending",
    node: String? = "node-1",
    sidecar: Boolean = false,
    conditions: List<PodCondition> = emptyList(),
  ) =
    KubePod(
      PodMeta(name = "web-1", namespace = "shop"),
      PodSpec(nodeName = node, containers = listOf(ContainerSpec("app")), initContainers = listOf(ContainerSpec("plugins", restartPolicy = if (sidecar) "Always" else null), ContainerSpec("own-data"))),
      PodStatus(
        phase = phase,
        conditions = conditions,
        initContainerStatuses = listOf(ContainerStatus("plugins", state = plugins), ContainerStatus("own-data", state = ownData)),
        containerStatuses = listOf(ContainerStatus("app", state = app)),
      ),
    )

  @Test
  fun aContainerWaitsForTheInitContainerThatRuns() {
    val first = pod(running, waiting("PodInitializing"))
    assertEquals(StartWait("plugins", null), StartWait.of(first, "app"))
    assertEquals(StartWait("plugins", null), StartWait.of(first, "own-data"))
    assertNull(StartWait.of(first, "plugins"))
    assertEquals(StartWait("own-data", null), StartWait.of(pod(done, running), "app"))
    // Every init container is over: its own image or volumes are what is left.
    assertEquals(StartWait(null, null), StartWait.of(pod(done, done), "app"))
  }

  @Test
  fun aSidecarIsPassedOnceItRuns() {
    assertEquals(StartWait("own-data", null), StartWait.of(pod(running, running, sidecar = true), "app"))
    assertEquals(StartWait("plugins", null), StartWait.of(pod(waiting("ContainerCreating"), waiting("PodInitializing"), sidecar = true), "app"))
  }

  @Test
  fun whatKeepsItFromStartingIsTold() {
    assertEquals(StartWait(null, "ImagePullBackOff"), StartWait.of(pod(done, done, app = waiting("ImagePullBackOff")), "app"))
    assertEquals(StartWait("own-data", "CrashLoopBackOff"), StartWait.of(pod(done, waiting("CrashLoopBackOff")), "app"))
    val refused = listOf(PodCondition(type = "PodScheduled", status = "False", reason = "Unschedulable"))
    assertEquals(StartWait(null, "Unschedulable"), StartWait.of(pod(ContainerState(), ContainerState(), node = null, conditions = refused), "app"))
    assertEquals(StartWait(null, null), StartWait.of(pod(ContainerState(), ContainerState(), node = null), "app"))
  }

  @Test
  fun aContainerThatRanOrNeverWillIsNotWaitedFor() {
    assertNull(StartWait.of(pod(done, done, app = running, phase = "Running"), "app"))
    assertNull(StartWait.of(pod(done, done, app = done, phase = "Running"), "app"))
    // An evicted pod starts nothing more.
    assertNull(StartWait.of(pod(done, waiting("PodInitializing"), phase = "Failed"), "app"))
    assertNull(StartWait.of(pod(done, done), "gone"))
    assertNull(StartWait.of(pod(done, done), null))
  }
}
