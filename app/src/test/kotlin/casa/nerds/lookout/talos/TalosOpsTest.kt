package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import dev.talos.api.common.Common
import dev.talos.api.machine.Machine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TalosOpsTest {

  @Test
  fun aServiceRestartNamesTheService() {
    val op = TalosOp.ServiceRestart("10.5.0.3", "kubelet")
    assertEquals("machine.MachineService/ServiceRestart", op.method)
    assertEquals("kubelet", Machine.ServiceRestartRequest.parseFrom(op.message()).id)
    assertEquals("node: 10.5.0.3\nmachine.MachineService/ServiceRestart\n  id: kubelet", TalosOps.shown(op).en())
  }

  @Test
  fun aRebootIsSentInTheDefaultMode() {
    val op = TalosOp.Reboot(null)
    assertEquals("machine.MachineService/Reboot", op.method)
    assertEquals(Machine.RebootRequest.Mode.DEFAULT, Machine.RebootRequest.parseFrom(op.message()).mode)
    assertEquals("machine.MachineService/Reboot\n  mode: DEFAULT", TalosOps.shown(op).en())
  }

  @Test
  fun handingOffLeadershipHasNoField() {
    val op = TalosOp.ForfeitLeadership("10.5.0.2")
    assertEquals("machine.MachineService/EtcdForfeitLeadership", op.method)
    assertEquals(0, op.message().size)
    assertEquals("node: 10.5.0.2\nmachine.MachineService/EtcdForfeitLeadership\n  (no field)", TalosOps.shown(op).en())
  }

  @Test
  fun theMachinesAnswerIsToldInAFewWords() {
    val restarted = Machine.ServiceRestartResponse.newBuilder().addMessages(Machine.ServiceRestart.newBuilder().setResp("Service \"kubelet\" restarted")).build().toByteArray()
    assertEquals("Service \"kubelet\" restarted", TalosOps.answer(TalosOp.ServiceRestart(null, "kubelet"), restarted).en())
    assertEquals("The machine accepted the reboot", TalosOps.answer(TalosOp.Reboot(null), Machine.RebootResponse.newBuilder().addMessages(Machine.Reboot.getDefaultInstance()).build().toByteArray()).en())
    val handed = Machine.EtcdForfeitLeadershipResponse.newBuilder().addMessages(Machine.EtcdForfeitLeadership.newBuilder().setMember("cp-2")).build().toByteArray()
    assertEquals("Leadership handed to cp-2", TalosOps.answer(TalosOp.ForfeitLeadership(null), handed).en())
    val kept = Machine.EtcdForfeitLeadershipResponse.newBuilder().addMessages(Machine.EtcdForfeitLeadership.getDefaultInstance()).build().toByteArray()
    assertEquals("This member was not the leader: nothing changed", TalosOps.answer(TalosOp.ForfeitLeadership(null), kept).en())
  }

  @Test
  fun anErrorInsideTheAnswerFails() {
    val failed = Machine.RebootResponse.newBuilder().addMessages(Machine.Reboot.newBuilder().setMetadata(Common.Metadata.newBuilder().setError("rpc error: sequence in progress"))).build().toByteArray()
    val e = runCatching { TalosOps.answer(TalosOp.Reboot("10.5.0.3"), failed).en() }.exceptionOrNull()
    assertEquals("The machine answered: rpc error: sequence in progress", e?.en())
  }

  @Test
  fun aRefusalNamesTheRolesAndAnythingElseKeepsTheMachinesWords() {
    assertTrue(TalosOps.failure(GrpcException(7, "rpc error: code = PermissionDenied desc = not authorized")).en().contains("os:admin or os:operator"))
    assertEquals("The machine answered: service \"machined\" doesn't support restart operation via API", TalosOps.failure(GrpcException(2, "rpc error: code = Unknown desc = service \"machined\" doesn't support restart operation via API")).en())
    assertEquals("boom", TalosOps.failure(IllegalStateException("boom")).en())
  }
}
