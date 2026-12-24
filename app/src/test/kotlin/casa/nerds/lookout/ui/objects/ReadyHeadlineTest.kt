package casa.nerds.lookout.ui.objects

import casa.nerds.lookout.kube.ContainerSpec
import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.ObjectStates
import casa.nerds.lookout.kube.PodSpec
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.StateRunning
import casa.nerds.lookout.kube.StateTerminated
import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadyHeadlineTest {

  @Test
  fun aSurgeReadsAsAllReadyNotMoreThanAll() {
    assertEquals("4 of 4 ready", ObjectViewModel.readyOf(ready = 5, want = 4).en())
  }

  @Test
  fun fewerReadyThanWantedReadsAsItIs() {
    assertEquals("2 of 4 ready", ObjectViewModel.readyOf(ready = 2, want = 4).en())
    assertEquals("0 of 0 ready", ObjectViewModel.readyOf(ready = 1, want = 0).en())
  }

  private val running = ContainerState(running = StateRunning())

  /** A pod with a plain init container that ended, a sidecar and one regular container. */
  private fun pod(sidecarReady: Boolean, appReady: Boolean) =
    KubePod(
      spec = PodSpec(containers = listOf(ContainerSpec("app")), initContainers = listOf(ContainerSpec("migrate"), ContainerSpec("logs", restartPolicy = "Always"))),
      status =
        PodStatus(
          phase = "Running",
          initContainerStatuses = listOf(ContainerStatus("migrate", state = ContainerState(terminated = StateTerminated(reason = "Completed", exitCode = 0))), ContainerStatus("logs", ready = sidecarReady, state = running)),
          containerStatuses = listOf(ContainerStatus("app", ready = appReady, state = running)),
        ),
    )

  @Test
  fun aPodCountsItsSidecarsWithItsContainersAndLeavesPlainInitContainersOut() {
    assertEquals("2 of 2 containers ready", ObjectStates.containersReady(pod(sidecarReady = true, appReady = true)).en())
    assertEquals("1 of 2 containers ready", ObjectStates.containersReady(pod(sidecarReady = false, appReady = true)).en())
  }

  @Test
  fun aContainerTheKubeletHasNotReportedYetCountsAsNotReady() {
    val pending = KubePod(spec = pod(true, true).spec, status = PodStatus(phase = "Pending"))
    assertEquals("0 of 2 containers ready", ObjectStates.containersReady(pending).en())
  }
}
