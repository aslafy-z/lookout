package casa.nerds.lookout.kube

import org.junit.Assert.assertFalse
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
