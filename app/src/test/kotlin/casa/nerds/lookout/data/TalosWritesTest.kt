package casa.nerds.lookout.data

import casa.nerds.lookout.text.en
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.TalosOp
import dev.talos.api.machine.Machine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosWritesTest {

  private var readOnly = false
  private val called = mutableListOf<TalosOp>()
  private var answer: () -> ByteArray = { Machine.RebootResponse.newBuilder().addMessages(Machine.Reboot.getDefaultInstance()).build().toByteArray() }

  private fun writes() =
    TalosWrites(WriteGate { readOnly }) {
      called += it
      answer()
    }

  @Test
  fun aCallIsSentAndItsAnswerToldInAFewWords() = runTest {
    val said = writes().send(TalosOp.Reboot("10.5.0.3"))
    assertEquals("The machine accepted the reboot", said.en())
    assertEquals(listOf<TalosOp>(TalosOp.Reboot("10.5.0.3")), called)
  }

  @Test
  fun aReadOnlyClusterRefusesBeforeAnythingIsSent() = runTest {
    readOnly = true
    val e = runCatching { writes().send(TalosOp.ServiceRestart("10.5.0.3", "kubelet")) }.exceptionOrNull()
    assertTrue(e is ReadOnlyException)
    assertTrue(called.isEmpty())
  }

  @Test
  fun aRefusalIsToldInAFewWords() = runTest {
    answer = { throw GrpcException(7, "rpc error: code = PermissionDenied desc = not authorized") }
    val e = runCatching { writes().send(TalosOp.ForfeitLeadership(null)) }.exceptionOrNull()
    assertTrue(e is IllegalStateException)
    assertTrue(e!!.en().contains("os:admin or os:operator"))
  }
}
