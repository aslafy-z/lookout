package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerHealthTest {

  private fun container(state: ContainerState) = ContainerStatus(name = "main", state = state)

  @Test
  fun aContainerThatExitedWithZeroCompletedAndDoesNotFail() {
    val c = container(ContainerState(terminated = StateTerminated(reason = "Completed", exitCode = 0)))
    assertTrue(c.completed)
    assertFalse(c.failing)
  }

  @Test
  fun aContainerThatExitedWithAnErrorFails() {
    val c = container(ContainerState(terminated = StateTerminated(reason = "Error", exitCode = 1)))
    assertFalse(c.completed)
    assertTrue(c.failing)
  }

  @Test
  fun aContainerKilledForMemoryFails() {
    assertTrue(container(ContainerState(terminated = StateTerminated(reason = "OOMKilled", exitCode = 137))).failing)
  }

  @Test
  fun aContainerKilledForMemoryFailsEvenWithAZeroExit() {
    val c = container(ContainerState(terminated = StateTerminated(reason = "OOMKilled", exitCode = 0)))
    assertTrue(c.failing)
    assertFalse(c.completed)
  }

  @Test
  fun aZeroExitWithAReasonOtherThanCompletedFails() {
    val c = container(ContainerState(terminated = StateTerminated(reason = "ContainerStatusUnknown", exitCode = 0)))
    assertTrue(c.failing)
    assertFalse(c.completed)
  }

  @Test
  fun aZeroExitWithoutAReasonCompleted() {
    val c = container(ContainerState(terminated = StateTerminated(exitCode = 0)))
    assertTrue(c.completed)
    assertFalse(c.failing)
  }

  @Test
  fun aContainerThatNeverRanSaysNoRestarts() {
    fun line(status: ContainerStatus?, problem: String? = null) = PodContainer(Entry("main"), status).line(problem?.let(::raw))?.en()
    val pulling = container(ContainerState(waiting = StateWaiting(reason = "ImagePullBackOff")))
    assertEquals("Waiting", line(null))
    assertEquals("ImagePullBackOff", line(pulling))
    assertNull("the headline says it", line(pulling, "ImagePullBackOff"))
    assertEquals("Running · 0 restarts", line(container(ContainerState(running = StateRunning("2026-12-25T01:00:00Z")))))
    assertEquals("Completed · 0 restarts", line(container(ContainerState(terminated = StateTerminated(reason = "Completed")))))
    val crashing = ContainerStatus(name = "main", restartCount = 6, state = ContainerState(waiting = StateWaiting(reason = "CrashLoopBackOff")))
    assertEquals("CrashLoopBackOff · 6 restarts", line(crashing))
    assertEquals("6 restarts", line(crashing, "CrashLoopBackOff"))
  }

  @Test
  fun aDeviceThatIsUnhealthyIsNamedWithItsDriver() {
    fun told(state: String, vararg devices: String, stopped: Boolean = false): List<String> {
      val status = """{"name":"main","ready":true,"state":$state,"allocatedResourcesStatus":[${devices.joinToString(",")}]}"""
      return PodContainer(Entry("main"), KubeClient.json.decodeFromString(ContainerStatus.serializer(), status), stopped).unhealthyDevices.map { it.en() }
    }
    val running = """{"running":{"startedAt":"2026-12-25T01:00:00Z"}}"""
    val plugin = """{"name":"example.com/gpu","resources":[{"resourceID":"GPU-1","health":"Healthy"},{"resourceID":"GPU-2","health":"Unhealthy"}]}"""
    val claimed = """{"name":"claim:gpu/one","resources":[{"resourceID":"gpu.example.com/worker-1/gpu-0","health":"Unhealthy","message":"too many memory errors"}]}"""
    assertEquals(listOf("Unhealthy device: GPU-2 (example.com/gpu)", "Unhealthy device: gpu-0 (gpu.example.com) · too many memory errors"), told(running, plugin, claimed))
    // A driver that tells nothing of its devices leaves them Unknown.
    assertEquals(emptyList<String>(), told(running, """{"name":"claim:gpu","resources":[{"resourceID":"gpu.example.com/worker-1/gpu-0","health":"Unknown"}]}"""))
    assertEquals(emptyList<String>(), told("""{"terminated":{"exitCode":0,"reason":"Completed"}}""", plugin))
    assertEquals(emptyList<String>(), told(running, plugin, stopped = true))
  }

  @Test
  fun aPodWhoseContainersCompletedHasNoProblem() {
    val done = ContainerStatus(name = "main", state = ContainerState(terminated = StateTerminated(reason = "Completed", exitCode = 0)))
    assertNull(KubePod(status = PodStatus(phase = "Succeeded", containerStatuses = listOf(done))).problem)
  }

  @Test
  fun aPodWithAContainerKilledForMemoryNamesIt() {
    val killed = ContainerStatus(name = "main", state = ContainerState(terminated = StateTerminated(reason = "OOMKilled", exitCode = 0)))
    assertEquals("OOMKilled", KubePod(status = PodStatus(phase = "Running", containerStatuses = listOf(killed))).problem)
  }

  @Test
  fun aContainerInACrashLoopFails() {
    val c = container(ContainerState(waiting = StateWaiting("CrashLoopBackOff")))
    assertTrue(c.failing)
    assertFalse(c.completed)
  }

  @Test
  fun aContainerThatRunsOrIsCreatedNeitherFailsNorCompleted() {
    listOf(ContainerState(running = StateRunning()), ContainerState(waiting = StateWaiting("ContainerCreating"))).forEach {
      assertFalse(container(it).failing)
      assertFalse(container(it).completed)
    }
  }
}
