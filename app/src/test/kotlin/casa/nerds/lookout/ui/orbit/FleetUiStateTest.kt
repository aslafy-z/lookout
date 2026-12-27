package casa.nerds.lookout.ui.orbit

import casa.nerds.lookout.data.Fix
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.en
import casa.nerds.lookout.integrations.AlertmanagerModule
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.Fleet
import casa.nerds.lookout.kube.MachineRank
import casa.nerds.lookout.kube.MachineUse
import casa.nerds.lookout.kube.NodeDisk
import casa.nerds.lookout.kube.NodeDisks
import casa.nerds.lookout.kube.VolumeUse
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
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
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
  fun theStartATalosApiTellsComesBeforeThatOfItsKubelet() {
    val before = Instant.parse("2026-12-01T08:00:00Z")
    val after = Instant.parse("2026-12-08T11:00:00Z")
    val state =
      FleetUiState.Ready("demo", "demo")
        .withTalos("cp-1") { it.copy(started = after) }
        .withKubelets(VolumeUse(starts = mapOf("cp-1" to before, "w-1" to after)), now)
        .withRows(rows("cp-1", "w-1", "w-2"))
    assertEquals(listOf(after, after, null), state.machines!!.map { it.started })
    assertEquals(listOf(after, before, null), state.withKubelets(VolumeUse(starts = mapOf("w-1" to before)), now).machines!!.map { it.started })
    assertEquals("no talosconfig any more", listOf(before, after, null), state.withoutTalos().machines!!.map { it.started })
  }

  @Test
  fun aDiskNowTellsIsOnTheRowOfItsMachine() {
    fun disk(percent: Long, since: Instant? = null) = NodeDisk(100, 100 - percent, fullSince = since)
    val use = VolumeUse(disks = mapOf("w-1" to NodeDisks(disk(82, since = now.minusSeconds(600))), "w-2" to NodeDisks(disk(82, since = now)), "w-3" to NodeDisks(disk(40), pressed = true)))
    val state = FleetUiState.Ready("demo", "demo").withKubelets(use, now).withRows(rows("cp-1", "w-1", "w-2", "w-3"))
    val machines = state.machines.orEmpty()
    assertEquals("not one that came close a moment ago, nor one whose pressure is over", listOf(null, 82, null, null), machines.map { it.disk?.percent })
    assertEquals(listOf(MachineRank.FINE, MachineRank.LOOK), machines.take(2).map { it.rank })
    assertEquals(listOf(null, null), state.withKubelets(VolumeUse(), now).machines!!.take(2).map { it.disk })
    val pressed = state.withRows(rows("w-3").map { it.copy(pressures = listOf("DiskPressure")) }).machines!!.single()
    assertEquals("room is back, the pressure not yet lifted", true, pressed.disk?.back)
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun onlyTheKubeletOfADiskToldIsFollowed() = runTest {
    fun disks(percent: Long) = NodeDisks(NodeDisk(100, 100 - percent))
    val reads = MutableStateFlow(Loaded<VolumeUse>())
    val kubelet = MutableStateFlow(Loaded<MachineUse>())
    val asked = mutableListOf<String>()
    val told = mutableListOf<Double?>()
    val job =
      launch {
        kubeletsTold(reads, { testScheduler.currentTime }) { node ->
            asked += node
            kubelet
          }
          .collect { use -> told += use.disks["w-1"]?.main?.percent }
      }
    fun use(percent: Long) = Loaded(MachineUse(emptyMap(), null, disks(percent), null), fetchedAt = testScheduler.currentTime)
    delay(60_000)
    reads.value = Loaded(VolumeUse(disks = mapOf("w-1" to disks(92), "w-2" to disks(40))), fetchedAt = testScheduler.currentTime)
    delay(60_000)
    assertEquals("not the one with room", listOf("w-1"), asked)
    assertEquals("as Now told it, until its own kubelet answers", listOf<Double?>(92.0), told)
    kubelet.value = use(95)
    delay(60_000)
    kubelet.value = kubelet.value.copy(refreshing = true)
    delay(60_000)
    assertEquals("a read on its way changes nothing", listOf<Double?>(92.0, 95.0), told)
    kubelet.value = kubelet.value.copy(refreshing = false, error = ReadFailure.of(IOException("reset")))
    delay(60_000)
    assertNull("not told while it does not answer", told.last())
    kubelet.value = use(40)
    delay(60_000)
    assertEquals("room again", 40.0, told.last()!!, 0.01)
    reads.value = Loaded(VolumeUse(disks = mapOf("w-1" to disks(40))), fetchedAt = testScheduler.currentTime)
    delay(60_000)
    assertEquals("nothing to follow without a disk to tell", listOf("w-1"), asked)
    job.cancel()
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test
  fun aDiskReadLongAgoWaitsForItsKubelet() = runTest {
    val full = NodeDisks(NodeDisk(100, 5))
    val kubelet = MutableStateFlow(Loaded<MachineUse>())
    val told = mutableListOf<Boolean>()
    val starts = mapOf("w-1" to now)
    delay(60 * 60_000)
    val job = launch { kubeletsTold(MutableStateFlow(Loaded(VolumeUse(disks = mapOf("w-1" to full), starts = starts), fetchedAt = 1)), { testScheduler.currentTime }) { kubelet }.collect { told += it.disks.isNotEmpty() && it.starts == starts } }
    delay(60_000)
    kubelet.value = Loaded(MachineUse(emptyMap(), null, full, null), fetchedAt = testScheduler.currentTime)
    delay(60_000)
    assertEquals(listOf(false, true), told)
    job.cancel()
  }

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
  fun aTalosconfigRemovedTakesWhatTheTalosApiTold() {
    val paired = FleetUiState.Ready("demo", "demo").withRows(rows("cp-1", "w-1")).withTalos("cp-1") { it.copy(version = "v1.11.5", error = raw("silent")) }
    val without = paired.withoutTalos()
    assertEquals(listOf(null, null), without.machines!!.map { it.talosVersion })
    assertEquals(listOf(null, null), without.withRows(rows("cp-1", "w-1")).machines!!.map { it.talosError })
  }

  @Test
  fun aFailedReadKeepsTheVersionAndAnAnswerClearsTheFailure() {
    val failed = FleetUiState.Ready("demo", "demo").withRows(rows("cp-1")).withTalos("cp-1") { it.copy(version = "v1.11.5") }.withTalos("cp-1") { it.copy(error = raw("silent")) }
    assertEquals("v1.11.5", failed.machines!!.single().talosVersion)
    assertEquals(raw("silent"), failed.machines.single().talosError)
    assertNull(failed.withTalos("cp-1") { it.copy(version = "v1.11.6", error = null) }.machines!!.single().talosError)
  }

  @Test
  fun theCriticalAlertsStayOnTheRowsMadeAfterAndGoWithTheirSource() {
    val full = AmAlert(labels = mapOf("alertname" to "DiskFull", "severity" to "critical", "node" to "w-1"))
    val state = FleetUiState.Ready("demo", "demo").withAlerts(IntegrationKind.ALERTMANAGER, AlertmanagerModule.firing(Integration(IntegrationKind.ALERTMANAGER, raw("")) to listOf(full)).machines).withRows(rows("cp-1", "w-1"))
    assertEquals(listOf(emptyList(), listOf("DiskFull")), state.machines!!.sortedBy { it.name }.map { it.criticalAlerts })
    assertTrue(state.withAlerts(IntegrationKind.ALERTMANAGER, emptyMap()).machines!!.all { it.criticalAlerts.isEmpty() })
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

  private val talosNodes = Fleet.machines(listOf(talosNode("cp-1", "10.7.0.11"), talosNode("cp-2", "10.7.0.12")), now)

  @Test
  fun theMachineAtRestFromTheNodesWaitsForEveryTalosApiThenFollowsTheWorst() {
    val nodes = FleetUiState.Ready("demo", "demo", talos = true, talosKnown = true, podsByMachine = emptyMap()).withRows(talosNodes)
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
    // A Talos API that takes too long: the list names one from what it knows.
    val waited = one.copy(talosWaited = true)
    assertEquals(MachineKey("10.7.0.11", "cp-1"), waited.restRows().first())
    assertTrue(waited.restSettled)
    // Without a talosconfig nothing waits for the Talos API: the nodes tell.
    val plain = FleetUiState.Ready("demo", "demo", talosKnown = true, podsByMachine = emptyMap()).withRows(talosNodes)
    assertEquals(listOf(MachineKey(null, "cp-1"), MachineKey(null, "cp-2")), plain.restRows())
    assertTrue(plain.restSettled)
  }

  @Test
  fun theMachineAtRestWaitsForThePodsAndForTalosToBeLookedUp() {
    val told = FleetUiState.Ready("demo", "demo", talosKnown = true).withRows(talosNodes)
    // Pods failing on cp-2 would put it first: nothing is named before the pod list answers or fails.
    assertEquals(emptyList<MachineKey>(), told.restRows())
    assertFalse(told.restSettled)
    assertTrue(told.copy(problem = casa.nerds.lookout.data.ReadFailure.of(java.io.IOException("boom")), podsFailed = true).restSettled)
    // A node list read before and failing again is no answer of the pods.
    assertFalse(told.copy(problem = casa.nerds.lookout.data.ReadFailure.of(java.io.IOException("boom"))).restSettled)
    // Before the talosconfig is looked up, the rows' pages could be a node's that become a machine's.
    val unknown = FleetUiState.Ready("demo", "demo", podsByMachine = emptyMap()).withRows(talosNodes)
    assertEquals(emptyList<MachineKey>(), unknown.restRows())
    assertFalse(unknown.restSettled)
  }

  /** What the pane beside the list shows after each of [states], from nothing, as `OfferRest` decides it. */
  private fun pane(vararg states: FleetUiState.Ready): List<androidx.navigation3.runtime.NavKey?> {
    var shown: androidx.navigation3.runtime.NavKey? = null
    return states.map { s -> casa.nerds.lookout.navigation.restNext(shown, s.restRows(), s.restSettled, "demo").also { shown = it } }
  }

  @Test
  fun thePaneBesideNeverShowsTheClusterBeforeAMachine() {
    val reading = FleetUiState.Ready("demo", "demo")
    val known = reading.copy(talos = true, talosKnown = true)
    val nodes = known.withRows(talosNodes)
    val pods = nodes.copy(podsByMachine = emptyMap()).withRows(talosNodes)
    val one = pods.withTalos("cp-1") { it.copy(version = "v1.11.5") }
    val both = one.withTalos("cp-2") { it.copy(error = raw("silent")) }
    assertEquals(listOf(null, null, null, null, null, MachineKey("10.7.0.12", "cp-2")), pane(reading, known, nodes, pods, one, both))
    // The deadline names one from what is known, a machine and not the cluster's page.
    assertEquals(MachineKey("10.7.0.11", "cp-1"), pane(pods, one.copy(talosWaited = true)).last())
    // A pod list that fails still lets the nodes name one.
    val failed = nodes.copy(problem = casa.nerds.lookout.data.ReadFailure.of(java.io.IOException("boom")), podsFailed = true).withTalos("cp-1") { it.copy(version = "v1.11.5") }.withTalos("cp-2") { it.copy(version = "v1.11.5") }
    assertEquals(MachineKey("10.7.0.11", "cp-1"), pane(nodes, failed).last())
    // The pod list failing before the nodes answered: the list still waits for them.
    val podsFailed = known.copy(problem = casa.nerds.lookout.data.ReadFailure.of(java.io.IOException("boom")), podsFailed = true)
    assertEquals(listOf(null, MachineKey("10.7.0.11", "cp-1")), pane(podsFailed, failed))
    // The nodes failing: nothing to name, the cluster's page says why.
    assertEquals(casa.nerds.lookout.navigation.ClusterKey("demo"), pane(podsFailed.copy(talos = false, nodesUnread = true)).last())
  }

  @Test
  fun theMachinesFromTheTalosApiAloneAreOfferedWhenTheNodesAreRefused() {
    // Nodes the credentials may not list read as none: the list shows the machines of the Talos API, once its roster answered.
    val answers = FleetTalos(version = "v1.11.5")
    val reading = FleetUiState.Ready("demo", "demo", machines = emptyList(), noNodeAccess = true, talos = true, talosKnown = true, aloneReading = true)
    assertFalse("the cluster's page would give way to a machine", reading.restSettled)
    val refused = reading.nodesRefused
    assertEquals("Access denied" to "These credentials may not list nodes.", refused?.title?.en() to refused?.body?.en())
    assertEquals(listOf(Fix.SEE_ACCESS), refused?.fixes)
    assertEquals(null, reading.copy(noNodeAccess = false).nodesRefused)
    val state = reading.copy(aloneReading = false, alone = listOf(alone("cp-1", "10.7.0.11", true, answers), alone("cp-2", "10.7.0.12", true, answers.copy(unhealthyServices = listOf("etcd")))))
    assertEquals(listOf(MachineKey("10.7.0.12", "cp-2"), MachineKey("10.7.0.11", "cp-1")), state.restRows())
    assertTrue(state.restSettled)
  }

  @Test
  fun theLiveRosterReplacesNodesHeldFromAnEarlierRun() {
    // A cold start with Kubernetes down and Talos up: the rows held on disk give way to the machines the Talos API names.
    val answers = FleetTalos(version = "v1.11.5")
    val held = FleetUiState.Ready("demo", "demo", talos = true, talosKnown = true).withRows(rows("cp-1"))
    val roster = listOf(alone("cp-1", "10.7.0.11", true, answers))
    assertEquals(null, held.copy(alone = roster).aloneShown)
    assertEquals(roster, held.copy(alone = roster, nodesHeld = true).aloneShown)
  }
}
