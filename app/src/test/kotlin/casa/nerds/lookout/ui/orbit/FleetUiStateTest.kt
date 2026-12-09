package casa.nerds.lookout.ui.orbit

import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeCondition
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeSpec
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.talos.MachineHealth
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
}
