package casa.nerds.lookout.data

import casa.nerds.lookout.text.en
import casa.nerds.lookout.kube.ExecEvent
import casa.nerds.lookout.kube.ExecStatus
import casa.nerds.lookout.kube.Tty
import casa.nerds.lookout.talos.DebugProfile
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.TalosDebugRun
import dev.talos.api.machine.Image
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosDebugShellsTest {

  private var readOnly = false
  private var covered = true
  private val opened = mutableListOf<ExecTarget>()
  private var pulled = 0
  private var ran = 0
  private var hungUp = false
  private val ended = mutableListOf<TalosDebugRun>()
  private val run = TalosDebugRun("10.5.0.2", "busybox:stable", DebugProfile.PRIVILEGED, listOf("sh"))

  /** A container that prints a secret and exits with 0. */
  private val tty =
    object : Tty {
      override val events: Flow<ExecEvent> = flowOf(ExecEvent.Output(stderr = false, "top-secret".toByteArray()), ExecEvent.Exit(ExecStatus.Success))

      override fun write(bytes: ByteArray) = true

      override fun resize(columns: Int, rows: Int) = Unit

      override suspend fun hangUp() {
        hungUp = true
      }
    }

  private fun shells(pulls: Flow<Image.ImageServicePullResponse> = flowOf(Image.ImageServicePullResponse.newBuilder().setName("docker.io/library/busybox:stable").build())) =
    TalosDebugShells(
      WriteGate { readOnly },
      TalosTarget { "worker-1" },
      { covered },
      { target, _ -> opened += target },
      {
        pulled++
        pulls
      },
      { _, _ ->
        ran++
        tty
      },
      { ended += it },
    )

  @Test
  fun aReadOnlyClusterPullsNothingAndRunsNothing() = runTest {
    readOnly = true
    assertTrue(runCatching { shells().pull(run, "worker-1", freshProof()).toList() }.exceptionOrNull() is ReadOnlyException)
    assertTrue(runCatching { shells().terminal(run, "worker-1", "busybox:stable") }.exceptionOrNull() is ReadOnlyException)
    assertEquals(0, pulled)
    assertEquals(0, ran)
  }

  @Test
  fun aRunForAnotherMachineOrForNoneAtAllPullsNothingAndOpensNoWindow() = runTest {
    assertTrue(runCatching { shells().pull(run, "worker-2", freshProof()).toList() }.isFailure)
    assertTrue(runCatching { shells().pull(run.copy(node = null), "worker-1", freshProof()).toList() }.isFailure)
    assertEquals(0, pulled)
    assertTrue(opened.isEmpty())
  }

  @Test
  fun aPullEndsOnTheNameTheMachineStoredTheImageUnder() = runTest {
    val states = shells().pull(run, "worker-1", freshProof()).toList()
    assertNull(states.first().name)
    assertEquals("docker.io/library/busybox:stable", states.last().name)
  }

  @Test
  fun aRefusedPullSaysWhichRoleItTakes() = runTest {
    val error = runCatching { shells(flow { throw GrpcException(7, "not authorized") }).pull(run, "worker-1", freshProof()).toList() }.exceptionOrNull()
    assertTrue(error is IllegalStateException)
    assertTrue(error!!.en().contains("os:admin"))
  }

  @Test
  fun aSessionRunsTheContainerWhenCollectedAndEndsOnItsExitCode() = runTest {
    val session = shells().terminal(run, "worker-1", "docker.io/library/busybox:stable")
    assertEquals(1, ran)
    assertEquals(TerminalEvent.End(0), session.events.toList().last())
  }

  @Test
  fun theMachineIsToldChangedOnceTheContainerIsGone() = runTest {
    val session = shells().terminal(run, "worker-1", "busybox:stable")
    assertTrue(ended.isEmpty())
    session.events.toList()
    assertEquals(listOf(run), ended)
  }

  @Test
  fun aSessionLeftIsHungUp() = runTest {
    shells().terminal(run, "worker-1", "busybox:stable").close()
    assertTrue(hungUp)
  }

  @Test
  fun aClusterTurnedReadOnlyRefusesWhatIsTypedNext() = runTest {
    val session = shells().terminal(run, "worker-1", "busybox:stable")
    readOnly = true
    assertTrue(runCatching { session.write("reboot\n".toByteArray()) }.exceptionOrNull() is ReadOnlyException)
  }

  @Test
  fun theShellOfAMachineIsUnlockedForAPlaceNoPodCanHave() {
    assertEquals(ExecTarget("", "cp-1", "talos-debug"), TalosDebugShells.target("cp-1"))
  }

  @Test
  fun aPullTakesAFreshProofAndOpensTheMachinesShellWindow() = runTest {
    assertTrue(runCatching { shells().pull(run, "worker-1", null).toList() }.exceptionOrNull() is NotUnlockedException)
    assertEquals(0, pulled)
    assertTrue(opened.isEmpty())
    val used = freshProof()
    shells().pull(run, "worker-1", used).toList()
    assertEquals(listOf(TalosDebugShells.target("worker-1")), opened)
    assertTrue(runCatching { shells().pull(run, "worker-1", used).toList() }.exceptionOrNull() is NotUnlockedException)
    assertEquals(1, pulled)
  }

  @Test
  fun aRefusedPullOpensNoShellWindow() = runTest {
    assertTrue(runCatching { shells(flow { throw GrpcException(7, "not authorized") }).pull(run, "worker-1", freshProof()).toList() }.isFailure)
    assertTrue(opened.isEmpty())
  }

  @Test
  fun theContainerRunsOnlyInAnOpenShellWindowAndTypingStopsWhenItCloses() = runTest {
    covered = false
    assertTrue(runCatching { shells().terminal(run, "worker-1", "busybox:stable") }.exceptionOrNull() is NotUnlockedException)
    assertEquals(0, ran)
    covered = true
    val session = shells().terminal(run, "worker-1", "busybox:stable")
    covered = false
    assertTrue(runCatching { session.write("reboot\n".toByteArray()) }.exceptionOrNull() is NotUnlockedException)
  }
}
