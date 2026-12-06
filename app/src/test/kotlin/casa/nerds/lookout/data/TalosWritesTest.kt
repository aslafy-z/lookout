package casa.nerds.lookout.data

import casa.nerds.lookout.text.en
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.TalosOp
import dev.talos.api.machine.Machine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosWritesTest {

  private var readOnly = false
  private var stored = emptyList<ExecRecord>()
  private var now = 1_000L
  private val called = mutableListOf<TalosOp>()
  private var answer: () -> ByteArray = { Machine.RebootResponse.newBuilder().addMessages(Machine.Reboot.getDefaultInstance()).build().toByteArray() }

  private fun writes() =
    TalosWrites(
      "lab",
      WriteGate { readOnly },
      ExecJournal({ stored }, { stored = it }),
      call = {
        called += it
        now += 250
        answer()
      },
      clock = { now },
    )

  @Test
  fun aCallIsSentAndRecordedWithItsFieldsAndTheAnswer() = runTest {
    val said = writes().send("worker-1", TalosOp.Reboot("10.5.0.3"))
    assertEquals("The machine accepted the reboot", said.en())
    assertEquals(listOf<TalosOp>(TalosOp.Reboot("10.5.0.3")), called)
    val r = stored.single()
    assertEquals(ExecRecord.MODE_TALOS_CALL, r.mode)
    assertEquals("worker-1", r.node)
    assertEquals("lab", r.cluster)
    assertEquals(listOf("machine.MachineService/Reboot", "mode: DEFAULT"), r.argv)
    assertEquals(0, r.exit)
    assertNull(r.drop)
    assertEquals(250L, r.durationMs)
  }

  @Test
  fun aReadOnlyClusterRefusesBeforeAnythingIsSentOrRecorded() = runTest {
    readOnly = true
    val e = runCatching { writes().send("worker-1", TalosOp.ServiceRestart("10.5.0.3", "kubelet")) }.exceptionOrNull()
    assertTrue(e is ReadOnlyException)
    assertTrue(called.isEmpty())
    assertTrue(stored.isEmpty())
  }

  @Test
  fun aRefusalIsRecordedWithItsStatusAndToldInAFewWords() = runTest {
    answer = { throw GrpcException(7, "rpc error: code = PermissionDenied desc = not authorized") }
    val e = runCatching { writes().send("cp-1", TalosOp.ForfeitLeadership(null)) }.exceptionOrNull()
    assertTrue(e!!.en().contains("os:admin or os:operator"))
    val r = stored.single()
    assertEquals(7, r.exit)
    assertEquals(e.message, r.drop)
    assertEquals(listOf("machine.MachineService/EtcdForfeitLeadership"), r.argv)
  }

  @Test
  fun theRecordIsWrittenBeforeTheCallSoALostAnswerLeavesATrace() = runTest {
    var seen = emptyList<ExecRecord>()
    answer = {
      seen = stored
      Machine.ServiceRestartResponse.getDefaultInstance().toByteArray()
    }
    writes().send("worker-1", TalosOp.ServiceRestart(null, "kubelet"))
    assertEquals(listOf("machine.MachineService/ServiceRestart", "id: kubelet"), seen.single().argv)
    assertNull(seen.single().exit)
    assertEquals(1, stored.size)
  }
}
