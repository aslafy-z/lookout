package casa.nerds.lookout.ui.shell

import casa.nerds.lookout.kube.ContainerSpec
import casa.nerds.lookout.kube.ContainerState
import casa.nerds.lookout.kube.ContainerStatus
import casa.nerds.lookout.kube.EphemeralContainerSpec
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodSpec
import casa.nerds.lookout.kube.PodStatus
import casa.nerds.lookout.kube.StateRunning
import casa.nerds.lookout.kube.StateTerminated
import casa.nerds.lookout.kube.StateWaiting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShellBlocksTest {

  private fun lines(n: Int, from: Int = 0) = (from until from + n).map { ShellLine("line $it", stderr = false) }

  @Test
  fun outputGoesToItsBlock() {
    val blocks = ShellBlocks.append(listOf(ShellBlock(0, "ls"), ShellBlock(1, "id")), 1, lines(2))
    assertEquals(0, blocks[0].lines.size)
    assertEquals(lines(2), blocks[1].lines)
  }

  @Test
  fun pastTheCapTheOldestLinesGoAndAreCounted() {
    var blocks = listOf(ShellBlock(0, "seq 1500"), ShellBlock(1, "seq 900"))
    blocks = ShellBlocks.append(blocks, 0, lines(1500))
    blocks = ShellBlocks.append(blocks, 1, lines(900))
    assertEquals(2000, blocks.sumOf { it.lines.size })
    assertEquals(400, blocks[0].cut)
    assertEquals("line 400", blocks[0].lines.first().text)
    assertEquals(0, blocks[1].cut)
    blocks = ShellBlocks.append(blocks, 1, lines(1200, from = 900))
    assertEquals(0, blocks[0].lines.size)
    assertEquals(1500, blocks[0].cut)
    assertEquals(100, blocks[1].cut)
    assertEquals(2000, blocks[1].lines.size)
    assertEquals("line 2099", blocks[1].lines.last().text)
  }

  @Test
  fun durationsReadShort() {
    assertEquals("120 ms", ShellBlocks.duration(120))
    assertEquals("3.2 s", ShellBlocks.duration(3_250))
    assertEquals("2 min 5 s", ShellBlocks.duration(125_400))
  }

  private fun pod(name: String, phase: String, vararg containers: Pair<String, Boolean>) =
    KubePod(
      PodMeta(name = name, namespace = "media"),
      PodSpec(containers = containers.map { ContainerSpec(it.first) }),
      PodStatus(
        phase = phase,
        containerStatuses = containers.map { (c, up) -> ContainerStatus(c, ready = up, state = if (up) ContainerState(running = StateRunning()) else ContainerState(waiting = StateWaiting("CrashLoopBackOff"))) },
      ),
    )

  @Test
  fun aWorkloadShellStartsOnItsFirstRunningAndReadyPod() {
    val crashing = pod("web-a", "Running", "app" to false)
    val half = pod("web-b", "Running", "app" to true, "sidecar" to false)
    val ready = pod("web-c", "Running", "app" to true, "sidecar" to true)
    assertEquals("web-c", ShellChoice.pod(listOf(crashing, half, ready))!!.metadata.name)
    assertEquals("web-b", ShellChoice.pod(listOf(crashing, half))!!.metadata.name)
    assertEquals("web-a", ShellChoice.pod(listOf(crashing))!!.metadata.name)
    assertNull(ShellChoice.pod(emptyList()))
  }

  @Test
  fun theContainerTappedIsPreselectedElseTheFirstRunning() {
    val half = pod("web-b", "Running", "init-db" to false, "app" to true, "sidecar" to true)
    assertEquals("sidecar", ShellChoice.container(half, "sidecar"))
    assertEquals("app", ShellChoice.container(half, null))
    assertEquals("app", ShellChoice.container(half, "gone"))
  }

  @Test
  fun theArgvShownIsTheOneSent() {
    assertEquals(listOf("/bin/busybox", "sh", "-c"), ShellChoice.argv("  /bin/busybox  sh -c "))
    assertEquals("""["sh", "-c", "<each line>"]""", ShellChoice.show(ShellChoice.command("sh", terminal = false), "<each line>"))
    assertEquals("""["bash"]""", ShellChoice.show(ShellChoice.command("bash", terminal = true), null))
  }

  @Test
  fun aRunningDebugContainerOfLookoutIsOfferedAndCanBePreselected() {
    val base = pod("tiny", "Running", "app" to true)
    val withDebug =
      base.copy(
        spec = base.spec.copy(ephemeralContainers = listOf(EphemeralContainerSpec("lookout-debug-ab12c", "busybox", "app"), EphemeralContainerSpec("lookout-debug-old00", "busybox", "app"), EphemeralContainerSpec("someone-else", "busybox", "app"))),
        status =
          base.status.copy(
            ephemeralContainerStatuses =
              listOf(
                ContainerStatus("lookout-debug-ab12c", state = ContainerState(running = StateRunning())),
                ContainerStatus("lookout-debug-old00", state = ContainerState(waiting = StateWaiting("ErrImagePull"))),
                ContainerStatus("someone-else", state = ContainerState(running = StateRunning())),
              )
          ),
      )
    assertEquals(listOf("lookout-debug-ab12c"), ShellChoice.debugContainers(withDebug))
    assertEquals("lookout-debug-ab12c", ShellChoice.container(withDebug, "lookout-debug-ab12c"))
    assertEquals(emptyList<String>(), ShellChoice.debugContainers(base))
  }

  /** A pod with a plain init container that ended, a sidecar in [sidecar] state and a running app. */
  private fun withSidecar(sidecar: ContainerState) =
    KubePod(
      PodMeta(name = "web-0", namespace = "media"),
      PodSpec(containers = listOf(ContainerSpec("app")), initContainers = listOf(ContainerSpec("migrate"), ContainerSpec("logs", restartPolicy = "Always"))),
      PodStatus(
        phase = "Running",
        initContainerStatuses = listOf(ContainerStatus("migrate", state = ContainerState(terminated = StateTerminated(reason = "Completed"))), ContainerStatus("logs", state = sidecar)),
        containerStatuses = listOf(ContainerStatus("app", ready = true, state = ContainerState(running = StateRunning()))),
      ),
    )

  @Test
  fun aRunningSidecarIsOfferedAfterTheContainersAndAPlainInitContainerNever() {
    val pod = withSidecar(ContainerState(running = StateRunning()))
    assertEquals(listOf("app", "logs"), pod.runningContainers)
    assertEquals(listOf("app", "logs"), ShellChoice.containers(pod))
    assertEquals("logs", ShellChoice.container(pod, "logs"))
    assertEquals("app", ShellChoice.container(pod, "migrate"))
  }

  @Test
  fun aSidecarThatDoesNotRunIsNotOffered() {
    val pod = withSidecar(ContainerState(waiting = StateWaiting("CrashLoopBackOff")))
    assertEquals(listOf("app"), pod.runningContainers)
    assertEquals(listOf("app"), ShellChoice.containers(pod))
  }
}
