package casa.nerds.lookout.data

import casa.nerds.lookout.text.en
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.TalosOp
import dev.talos.api.machine.Machine
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosWritesTest {

  private var readOnly = false
  private var hostname: String? = "worker-1"
  private val called = mutableListOf<TalosOp>()
  private val followed = mutableListOf<TalosOp>()
  private var answer: () -> ByteArray = { Machine.RebootResponse.newBuilder().addMessages(Machine.Reboot.getDefaultInstance()).build().toByteArray() }

  private fun writes() =
    TalosWrites(
      WriteGate { readOnly },
      TalosTarget { hostname },
      {
        called += it
        answer()
      },
    ) {
      followed += it
    }

  @Test
  fun aCallIsSentAndItsAnswerToldInAFewWords() = runTest {
    val said = writes().send(TalosOp.Reboot("10.5.0.3"), "worker-1", freshProof())
    assertEquals("The machine accepted the reboot", said.en())
    assertEquals(listOf<TalosOp>(TalosOp.Reboot("10.5.0.3")), called)
    assertEquals(called, followed)
  }

  @Test
  fun aReadOnlyClusterRefusesBeforeAnythingIsSent() = runTest {
    readOnly = true
    val e = runCatching { writes().send(TalosOp.ServiceRestart("10.5.0.3", "kubelet"), "worker-1", freshProof()) }.exceptionOrNull()
    assertTrue(e is ReadOnlyException)
    assertTrue(called.isEmpty())
    assertTrue(followed.isEmpty())
  }

  @Test
  fun aRefusalIsToldInAFewWords() = runTest {
    answer = { throw GrpcException(7, "rpc error: code = PermissionDenied desc = not authorized") }
    val e = runCatching { writes().send(TalosOp.ForfeitLeadership("10.5.0.2"), "worker-1", freshProof()) }.exceptionOrNull()
    assertTrue(e is IllegalStateException)
    assertTrue(e!!.en().contains("os:admin or os:operator"))
    assertTrue(followed.isEmpty())
  }

  @Test
  fun aDefragmentWhoseAnswerIsLostIsReadAgainAndNotToldAsAFailure() = runTest {
    answer = { throw IOException("unexpected end of stream") }
    val op = TalosOp.EtcdDefragment("10.5.0.2")
    val e = runCatching { writes().send(op, "worker-1", freshProof()) }.exceptionOrNull()
    assertTrue(e is TalosUnanswered)
    assertEquals(listOf<TalosOp>(op), followed)
  }

  @Test
  fun aCallThatNamesNoMachineIsNotSent() = runTest {
    val e = runCatching { writes().send(TalosOp.Reboot(null), "worker-1", freshProof()) }.exceptionOrNull()
    assertTrue(e?.en().orEmpty(), e!!.en().contains("no address"))
    assertTrue(called.isEmpty())
  }

  @Test
  fun aCallThatWouldReachAnotherMachineIsNotSent() = runTest {
    hostname = "cp-1"
    val e = runCatching { writes().send(TalosOp.Reboot("10.5.0.3"), "worker-1", freshProof()) }.exceptionOrNull()
    assertTrue(e?.en().orEmpty(), e!!.en().contains("cp-1") && e.en().contains("worker-1"))
    assertTrue(called.isEmpty())
    assertTrue(followed.isEmpty())
  }

  @Test
  fun aCallIsSentOnlyWithAFreshProofTakenOnce() = runTest {
    assertTrue(runCatching { writes().send(TalosOp.Reboot("10.5.0.3"), "worker-1", null) }.exceptionOrNull() is NotUnlockedException)
    assertTrue(called.isEmpty())
    val used = freshProof()
    writes().send(TalosOp.Reboot("10.5.0.3"), "worker-1", used)
    assertTrue(runCatching { writes().send(TalosOp.Reboot("10.5.0.3"), "worker-1", used) }.exceptionOrNull() is NotUnlockedException)
    assertEquals(1, called.size)
  }
}
