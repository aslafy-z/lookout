package casa.nerds.lookout.ui.orbit

import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.NodeAddress
import casa.nerds.lookout.kube.NodeSystemInfo
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeCondition
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeSpec
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.navigation.MachineKey
import casa.nerds.lookout.talos.MachineHealth
import casa.nerds.lookout.talos.RosterMachine
import casa.nerds.lookout.text.raw
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

  private fun talosNode(name: String, ip: String) =
    KubeNode(
      NodeMeta(name, mapOf("node-role.kubernetes.io/control-plane" to "")),
      NodeSpec(),
      NodeStatus(addresses = listOf(NodeAddress("InternalIP", ip)), conditions = listOf(NodeCondition("Ready", "True", "2026-12-08T09:00:00Z")), nodeInfo = NodeSystemInfo(osImage = "Talos (v1.11.5)")),
    )

  @Test
  fun theMachineAtRestFromTheNodesWaitsForEveryTalosApiThenFollowsTheWorst() {
    val nodes = FleetUiState.Ready("demo", "demo", talos = true).withRows(Fleet.machines(listOf(talosNode("cp-1", "10.7.0.11"), talosNode("cp-2", "10.7.0.12")), now))
    // The nodes alone would name cp-1, first by name: it would keep its place once cp-2 said a service is down.
    assertEquals(emptyList<MachineKey>(), nodes.restRows())
    assertFalse("the pane beside reads", nodes.restSettled)
    val one = nodes.withTalos("cp-1") { it.copy(version = "v1.11.5") }
    assertEquals(emptyList<MachineKey>(), one.restRows())
    assertFalse(one.restSettled)
    val both = one.withTalos("cp-2") { it.copy(version = "v1.11.5", unhealthyServices = listOf("etcd")) }
    assertEquals(listOf(MachineKey("10.7.0.12", "cp-2"), MachineKey("10.7.0.11", "cp-1")), both.restRows())
    assertTrue(both.restSettled)
    // A machine whose Talos API failed is told too: it is the one that most needs a look.
    assertEquals(MachineKey("10.7.0.12", "cp-2"), one.withTalos("cp-2") { it.copy(error = raw("silent")) }.restRows().first())
    // Without a talosconfig nothing waits for the Talos API: the nodes tell.
    val plain = FleetUiState.Ready("demo", "demo").withRows(Fleet.machines(listOf(talosNode("cp-1", "10.7.0.11"), talosNode("cp-2", "10.7.0.12")), now))
    assertEquals(listOf(MachineKey(null, "cp-1"), MachineKey(null, "cp-2")), plain.restRows())
    assertTrue(plain.restSettled)
  }

  @Test
  fun theMachinesFromTheTalosApiAloneAreOfferedWhenTheNodesAreRefused() {
    // Nodes the credentials may not list read as none: the list shows the machines of the Talos API.
    val answers = FleetTalos(version = "v1.11.5")
    val state = FleetUiState.Ready("demo", "demo", machines = emptyList(), noNodeAccess = true, talos = true, alone = listOf(alone("cp-1", "10.7.0.11", true, answers), alone("cp-2", "10.7.0.12", true, answers.copy(unhealthyServices = listOf("etcd")))))
    assertEquals(listOf(MachineKey("10.7.0.12", "cp-2"), MachineKey("10.7.0.11", "cp-1")), state.restRows())
    assertTrue(state.restSettled)
  }
}
