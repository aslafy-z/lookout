package casa.nerds.lookout.talos

import casa.nerds.lookout.text.en
import dev.talos.api.machine.Machine
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
  fun aDefragmentIsWaitedForAndADisarmTellsWhatItCleared() {
    val defragment = TalosOp.EtcdDefragment("10.5.0.2")
    assertTrue(defragment.patient)
    assertEquals("node: 10.5.0.2\nmachine.MachineService/EtcdDefragment\n  (no field)", TalosOps.shown(defragment).en())
    assertEquals("Database defragmented", TalosOps.answer(defragment, Machine.EtcdDefragmentResponse.getDefaultInstance().toByteArray()).en())
    val disarm = TalosOp.EtcdAlarmDisarm("10.5.0.2")
    assertEquals("machine.MachineService/EtcdAlarmDisarm", disarm.method)
    val alarms = listOf(1L, 2L).map { Machine.EtcdMemberAlarm.newBuilder().setMemberId(it).setAlarm(Machine.EtcdMemberAlarm.AlarmType.NOSPACE).build() }
    val cleared = Machine.EtcdAlarmDisarmResponse.newBuilder().addMessages(Machine.EtcdAlarmDisarm.newBuilder().addAllMemberAlarms(alarms)).build().toByteArray()
    assertEquals("Alarm cleared: NOSPACE", TalosOps.answer(disarm, cleared).en())
    assertEquals("etcd had no alarm to clear", TalosOps.answer(disarm, Machine.EtcdAlarmDisarmResponse.getDefaultInstance().toByteArray()).en())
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
  fun aDefragmentWhoseConnectionIsLostMayBeAtWorkStill() {
    val defragment = TalosOp.EtcdDefragment("10.5.0.2")
    assertTrue(TalosOps.unanswered(defragment, IOException("unexpected end of stream")))
    assertTrue(TalosOps.unanswered(defragment, GrpcException(14, "error reading from server: EOF")))
    assertFalse("the machine said no", TalosOps.unanswered(defragment, GrpcException(7, "not authorized")))
    assertFalse("nothing was sent", TalosOps.unanswered(defragment, ConnectException("refused")))
    assertFalse("nothing was sent", TalosOps.unanswered(defragment, NoRouteToHostException("No route to host")))
    assertFalse("answers at once", TalosOps.unanswered(TalosOp.Reboot("10.5.0.2"), IOException("unexpected end of stream")))
  }

  @Test
  fun aRefusalNamesTheRolesAndAnythingElseKeepsTheMachinesWords() {
    assertTrue(TalosOps.failure(GrpcException(7, "rpc error: code = PermissionDenied desc = not authorized")).en().contains("os:admin or os:operator"))
    assertEquals("The machine answered: service \"machined\" doesn't support restart operation via API", TalosOps.failure(GrpcException(2, "rpc error: code = Unknown desc = service \"machined\" doesn't support restart operation via API")).en())
    assertEquals("boom", TalosOps.failure(IllegalStateException("boom")).en())
  }
}
