package casa.nerds.lookout.ui.orbit

import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeCondition
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeSpec
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.talos.MachineHealth
import casa.nerds.lookout.talos.RosterMachine
import casa.nerds.lookout.text.raw
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FleetUiStateTest {

  private val now = Instant.parse("2026-12-08T12:00:00Z")

  private fun node(name: String) = KubeNode(NodeMeta(name, emptyMap()), NodeSpec(), NodeStatus(conditions = listOf(NodeCondition("Ready", "True", "2026-12-08T09:00:00Z"))))

  private fun rows(vararg names: String) = Fleet.machines(names.map(::node), now)

  @Test
  fun aTalosAnswerBeforeTheRowsIsOnTheRowsMadeAfter() {
    // The Now tab read each machine already: its value reaches the Machines tab before the node list made the rows.
    val state =
      FleetUiState.Ready("demo", "demo")
        .withTalos("cp-1") { it.copy(version = "v1.11.5", load1 = 0.4, cpus = 4) }
        .withTalos("cp-1") { it.copy(health = MachineHealth(stage = "running", ready = true)) }
        .withTalos("cp-1") { it.copy(link = "up") }
        .withRows(rows("cp-1", "w-1"))
    val cp = state.machines!!.first { it.name == "cp-1" }
    assertEquals("v1.11.5", cp.talosVersion)
    assertEquals(4, cp.cpus)
    assertEquals("running", cp.health?.stage)
    assertEquals("up", cp.link)
    assertNull(state.machines.first { it.name == "w-1" }.talosVersion)
  }

  @Test
  fun rowsMadeAgainKeepWhatTheTalosApiTold() {
    val state = FleetUiState.Ready("demo", "demo").withRows(rows("cp-1")).withTalos("cp-1") { it.copy(version = "v1.11.5") }.withRows(rows("cp-1", "w-1"))
    assertEquals("v1.11.5", state.machines!!.first { it.name == "cp-1" }.talosVersion)
  }

  @Test
  fun aFailedReadKeepsTheVersionAndAnAnswerClearsTheFailure() {
    val failed = FleetUiState.Ready("demo", "demo").withRows(rows("cp-1")).withTalos("cp-1") { it.copy(version = "v1.11.5") }.withTalos("cp-1") { it.copy(error = raw("silent")) }
    assertEquals("v1.11.5", failed.machines!!.single().talosVersion)
    assertEquals(raw("silent"), failed.machines.single().talosError)
    assertNull(failed.withTalos("cp-1") { it.copy(version = "v1.11.6", error = null) }.machines!!.single().talosError)
  }

  private fun alone(name: String, address: String, controlPlane: Boolean, talos: FleetTalos) = TalosAlone(RosterMachine(address, name, controlPlane, null), talos)

  @Test
  fun theMachineAtRestFromTheTalosApiAloneIsTheOneThatMostNeedsALook() {
    // The down day of the demo: cp-2 does not answer, cp-3 has etcd failed, the others answer.
    val answers = FleetTalos(version = "v1.11.5", cpus = 4, load1 = 0.4)
    val machines =
      listOf(
        alone("cp-1", "10.7.0.11", true, answers),
        alone("cp-2", "10.7.0.12", true, FleetTalos(error = raw("silent"))),
        alone("cp-3", "10.7.0.13", true, answers.copy(unhealthyServices = listOf("etcd"))),
        alone("worker-1", "10.7.0.21", false, answers),
      )
    assertEquals(listOf("cp-2", "cp-3", "cp-1", "worker-1"), TalosAlone.worstFirst(machines).map { it.name })
    // Before every machine answered or failed, none is named: cp-1 would keep its place once cp-2 said it is silent.
    assertEquals(emptyList<TalosAlone>(), TalosAlone.worstFirst(machines.map { if (it.name == "cp-2") it.copy(talos = FleetTalos()) else it }))
  }
}
