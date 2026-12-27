package casa.nerds.lookout.kube

import casa.nerds.lookout.talos.LoadLevel
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FleetTest {

  private val now = Instant.parse("2026-12-05T12:00:00Z")

  private fun node(name: String, zone: String?, ready: Boolean = true, cp: Boolean = false, os: String = "Talos (v1.14.7)", ip: String? = null) =
    KubeNode(
      NodeMeta(name, buildMap { zone?.let { put(Fleet.ZONE, it) }; if (cp) put("node-role.kubernetes.io/control-plane", "") }),
      NodeSpec(),
      NodeStatus(
        addresses = listOfNotNull(ip?.let { NodeAddress("InternalIP", it) }),
        conditions = listOf(NodeCondition("Ready", if (ready) "True" else "False", "2026-12-05T09:00:00Z")),
        nodeInfo = NodeSystemInfo(os, "v1.36.4"),
        allocatable = mapOf("cpu" to "11950m", "memory" to "65126512Ki", "pods" to "110"),
      ),
    )

  private fun pod(name: String, node: String?, status: String) = PodSummary("ns", name, node, status, 1, 1, 0)

  @Test
  fun aMachineReadsItsNode() {
    val m = Fleet.machine(node("wasabi", "space", ready = false), now)
    assertEquals(Duration.ofHours(3), m.notReadyFor)
    assertEquals("12 cores", m.cpu?.en())
    assertEquals("62.1 GiB", m.memory)
    assertEquals(110, m.maxPods)
    assertTrue(m.down)
  }

  @Test
  fun aPageLeftOpenFollowsItsMachineToANewAddress() {
    val nodes = listOf(node("wasabi", null, ip = "10.0.0.7"), node("nori", null, ip = "10.0.0.5"), node("bare", null))
    assertEquals("10.0.0.7", Fleet.addressNow("wasabi", nodes, opened = "10.0.0.5"))
    assertEquals("10.0.0.7", Fleet.addressNow("wasabi", nodes, opened = null))
    // Its Node has none, there is no such Node, or no list of them was read.
    assertEquals("10.0.0.9", Fleet.addressNow("bare", nodes, opened = "10.0.0.9"))
    assertEquals("10.0.0.9", Fleet.addressNow("gone", nodes, opened = "10.0.0.9"))
    assertEquals("10.0.0.9", Fleet.addressNow("wasabi", null, opened = "10.0.0.9"))
    assertNull(Fleet.addressNow("gone", nodes, opened = null))
  }

  @Test
  fun aMachineIsReachedAtItsInternalAddressElseAtItsExternalOne() {
    val inside = NodeAddress("InternalIP", "10.0.0.5")
    val outside = NodeAddress("ExternalIP", "203.0.113.5")
    val name = NodeAddress("Hostname", "wasabi")
    fun address(vararg told: NodeAddress) = KubeNode(status = NodeStatus(addresses = told.toList())).address
    assertEquals("10.0.0.5", address(name, outside, inside))
    assertEquals("203.0.113.5", address(name, outside))
    assertEquals(null, address(name))
  }

  @Test
  fun aMachineWithMoreLoadThanCpusIsInTroubleAndComesFirst() {
    val calm = Fleet.machine(node("alpha", "space"), now).copy(load1 = 3.0, cpus = 32)
    val busy = Fleet.machine(node("jupiter", "space"), now).copy(load1 = 149.0, cpus = 32)
    assertEquals(LoadLevel.OK, calm.load)
    assertEquals(false, calm.trouble)
    assertEquals(LoadLevel.OVERLOADED, busy.load)
    assertTrue(busy.trouble)
    // The load is about what runs on the machine: the machine itself is not down.
    assertEquals(false, busy.down)
    assertEquals(listOf("jupiter", "alpha"), Fleet.sites(listOf(calm, busy)).single().machines.map { it.name })
    // Until the Talos API told the load, nothing is flagged.
    assertEquals(LoadLevel.OK, Fleet.machine(node("polaris", "space"), now).load)
  }

  @Test
  fun podsAreCountedPerMachine() {
    val m = Fleet.withPods(Fleet.machine(node("jupiter", "space"), now), listOf(pod("a", "jupiter", "Running"), pod("b", "jupiter", "CrashLoopBackOff"), pod("c", "jupiter", "Pending"), pod("d", "jupiter", "Completed"), pod("e", "polaris", "Running")))
    assertEquals(3, m.pods)
    assertEquals(1, m.failing)
    assertEquals(1, m.pending)
  }

  @Test
  fun aDaemonSetOrAStaticPodBreakingOnAMachineIsTheMachines() {
    val up = Fleet.machine(node("jupiter", "space"), now)
    fun owned(name: String, status: String, kind: String, owner: String) = pod(name, "jupiter", status).copy(meta = PodMeta(ownerReferences = listOf(OwnerReference(kind = kind, name = owner))))
    val m =
      Fleet.withPods(
        up,
        listOf(
          owned("cilium-x7", "CrashLoopBackOff", "DaemonSet", "cilium"),
          owned("kube-apiserver-jupiter", "Error", "Node", "jupiter"),
          owned("web-1", "CrashLoopBackOff", "ReplicaSet", "web-5f"),
          owned("csi-node-q2", "Running", "DaemonSet", "csi-node"),
        ),
      )
    assertEquals(listOf("cilium", "kube-apiserver-jupiter"), m.nodePods)
    assertEquals(MachineRank.LOOK, m.rank)
    assertTrue(m.down)
    // A Deployment's pod failing there alone leaves the machine fine.
    assertEquals(MachineRank.FINE, Fleet.withPods(up, listOf(owned("web-1", "CrashLoopBackOff", "ReplicaSet", "web-5f"))).rank)
  }

  @Test
  fun aTerminatingPodIsOnItsMachineButNeitherPendingNorTrouble() {
    val m = Fleet.withPods(Fleet.machine(node("jupiter", "space"), now), listOf(pod("a", "jupiter", "Terminating"), pod("b", "jupiter", "ContainerCreating")))
    assertEquals(2, m.pods)
    assertEquals(1, m.pending)
    assertEquals(0, m.degraded)
  }

  @Test
  fun podsAreSortedByMachineOnce() {
    val pods = listOf(pod("a", "jupiter", "Running"), pod("b", "polaris", "Init:CrashLoopBackOff"), pod("c", "jupiter", "Pending"), pod("d", "jupiter", "Completed"), pod("e", null, "Pending"), pod("f", "jupiter", "Error"), pod("g", "gone", "Running"))
    val byMachine = Fleet.podsByMachine(pods)
    assertEquals(mapOf("jupiter" to listOf("a", "c", "f"), "polaris" to listOf("b"), "gone" to listOf("g")), byMachine.mapValues { (_, on) -> on.map { it.name } })
    // Every machine at once reads as each machine against the whole list, the empty one included.
    val machines = listOf("jupiter", "polaris", "empty").map { Fleet.machine(node(it, "space"), now) }
    assertEquals(machines.map { Fleet.withPods(it, pods) }, Fleet.withPods(machines, pods))
    assertEquals(Fleet.withPods(machines, pods), Fleet.withPods(machines, byMachine))
    assertEquals(listOf(3, 1, 0), Fleet.withPods(machines, pods).map { it.pods })
  }

  @Test
  fun thePodsOfAMachineListTroubleFirstAndLeaveOutTheFinished() {
    val pods = listOf(pod("a", "jupiter", "Running"), pod("b", "polaris", "Error"), pod("c", "jupiter", "Pending"), pod("d", "jupiter", "Completed"), pod("f", "jupiter", "Error"), pod("t", "jupiter", "Terminating"), pod("e", null, "Pending"))
    assertEquals(listOf("f", "c", "a", "t"), Fleet.podsOn("jupiter", pods).map { it.name })
    assertEquals(emptyList<String>(), Fleet.podsOn("empty", pods).map { it.name })
  }

  @Test
  fun troubledSitesAndMachinesComeFirst() {
    val ms = listOf(Fleet.machine(node("polaris", "amsterdam", cp = true), now), Fleet.machine(node("jupiter", "space"), now), Fleet.machine(node("wasabi", "space", ready = false), now), Fleet.machine(node("loose", null), now))
    val sites = Fleet.sites(ms)
    assertEquals(listOf("space", "amsterdam", null), sites.map { it.name })
    assertEquals(listOf("wasabi", "jupiter"), sites[0].machines.map { it.name })
    assertEquals(FleetSummary(ready = 3, machines = 4, sites = 2), Fleet.summary(ms))
  }

  @Test
  fun theMachineThatMostNeedsALookComesFirstWhateverItsGroup() {
    val ms = listOf(Fleet.machine(node("cp-1", null, cp = true), now), Fleet.machine(node("worker-1", null), now), Fleet.machine(node("worker-3", null, ready = false), now))
    assertEquals("the control planes lead the groups", "cp-1", Fleet.groups(ms, FleetGrouping.ROLE).first().machines.first().name)
    assertEquals("worker-3", Fleet.worstFirst(ms).first().name)
  }

  @Test
  fun aMachineThatJustJoinedIsOnItsWayUntilItsFirstReadyOrFiveMinutes() {
    fun joined(made: String, status: String = "False", since: String = made) =
      node("wasabi", "space").let { n ->
        n.copy(metadata = n.metadata.copy(creationTimestamp = made), status = n.status.copy(conditions = listOf(NodeCondition("Ready", status, since))))
      }
    val joins = Fleet.machine(joined("2026-12-05T11:58:00Z"), now)
    assertEquals(MachineRank.JOINING, joins.rank)
    assertEquals(Instant.parse("2026-12-05T11:58:00Z"), joins.joining)
    assertFalse(joins.down)
    assertEquals(MachineRank.FINE, Fleet.machine(joined("2026-12-05T11:58:00Z", "True"), now).rank)
    // Its network still does not start: something is wrong with it.
    assertEquals(MachineRank.DOWN, Fleet.machine(joined("2026-12-05T11:55:00Z"), now).rank)
    // It was ready and is no more, or its kubelet went silent.
    assertEquals(MachineRank.DOWN, Fleet.machine(joined("2026-12-05T11:57:00Z", since = "2026-12-05T11:59:00Z"), now).rank)
    assertEquals(MachineRank.DOWN, Fleet.machine(joined("2026-12-05T11:58:00Z", "Unknown"), now).rank)
  }

  @Test
  fun aStartupTaintNothingTakesAwayAsksForALook() {
    fun tainted(at: String, key: String = "node.cilium.io/agent-not-ready", cordoned: Boolean = false) = Fleet.machine(node("wasabi", "space").copy(spec = NodeSpec(cordoned, listOf(NodeTaint(key, "NoSchedule", at)))), now)
    val closed = tainted("2026-12-05T11:40:00Z")
    assertEquals(LeftClosed("node.cilium.io/agent-not-ready", Instant.parse("2026-12-05T11:40:00Z")), closed.closed)
    assertEquals(MachineRank.LOOK, closed.rank)
    assertEquals("it starts", MachineRank.FINE, tainted("2026-12-05T11:55:00Z").rank)
    assertEquals("one a person put", null, tainted("2026-12-05T11:40:00Z", "dedicated").closed)
    assertEquals("cordoned says it", null, tainted("2026-12-05T11:40:00Z", cordoned = true).closed)
  }

  @Test
  fun aMachineThatDoesNotAnswerIsDown() {
    val up = Fleet.machine(node("jupiter", "space"), now)
    assertEquals(MachineRank.DOWN, Fleet.machine(node("wasabi", "space", ready = false), now).rank)
    // Its Node may still say Ready while its Talos API is silent.
    assertEquals(MachineRank.DOWN, up.copy(talosError = raw("no answer in 10 s")).rank)
    assertEquals(MachineRank.DOWN, MachineRank.of(ready = false, talosSilent = true, critical = true, flagged = true, load = LoadLevel.OVERLOADED))
  }

  @Test
  fun aCriticalAlertIsWorseThanALookAndLessThanDown() {
    val up = Fleet.machine(node("alerted", "space"), now)
    val alerted = up.copy(criticalAlerts = listOf("NodeFilesystemAlmostOutOfSpace"))
    assertEquals(MachineRank.ALERT, alerted.rank)
    assertEquals(MachineRank.ALERT, alerted.copy(cordoned = true, load1 = 96.7, cpus = 24).rank)
    assertEquals(MachineRank.DOWN, alerted.copy(ready = false).rank)
    assertTrue(alerted.trouble)
    val look = up.copy(name = "a-look", cordoned = true)
    val down = up.copy(name = "z-down", ready = false)
    assertEquals(listOf("z-down", "alerted", "a-look"), Fleet.worstFirst(listOf(look, alerted, down)).map { it.name })
    // A site with an alert stands before one with a look, whatever their names.
    assertEquals(listOf("b", "a"), Fleet.sites(listOf(look.copy(zone = "a"), alerted.copy(zone = "b"))).map { it.name })
  }

  @Test
  fun aMachineThatAnswersIsALookHoweverLoadedItIs() {
    val up = Fleet.machine(node("jupiter", "space"), now)
    assertEquals(MachineRank.LOOK, up.copy(load1 = 96.7, cpus = 24).rank)
    assertEquals(MachineRank.LOOK, up.copy(load1 = 30.0, cpus = 24).rank)
    assertEquals(MachineRank.LOOK, up.copy(load1 = 96.7, cpus = 24, failing = 2, degraded = 2).rank)
    assertEquals(MachineRank.LOOK, up.copy(cordoned = true).rank)
    assertEquals(MachineRank.LOOK, up.copy(unhealthyServices = listOf("etcd")).rank)
    assertEquals(MachineRank.LOOK, up.copy(link = "down").rank)
    // What the metrics store says the machine runs short of is a look; below its thresholds it is fine.
    assertEquals(MachineRank.LOOK, up.copy(usage = NodeUsage(1.0, 2.0, memoryPressure = 12.0)).rank)
    assertEquals(MachineRank.LOOK, up.copy(usage = NodeUsage(1.0, 2.0, fullest = 88.0)).rank)
    assertEquals(MachineRank.FINE, up.copy(usage = NodeUsage(1.0, 2.0, memoryPressure = 3.0, fullest = 60.0)).rank)
  }

  @Test
  fun aFilesystemOfTheStoreIsToldOnceBesideTheDiskOfTheKubelet() {
    val disk = DiskFill(87, 13)
    fun other(fullest: Double, told: DiskFill?) = Fleet.machine(node("jupiter", "space"), now).copy(disk = told, usage = NodeUsage(1.0, 2.0, fullest = fullest)).otherFull
    assertEquals(88.0, other(88.0, null))
    assertNull("the same one", other(88.0, disk))
    assertNull("the same one, that filled between the two reads", other(92.0, disk))
    assertEquals("another one", 95.0, other(95.0, disk))
    assertNull(other(70.0, null))
  }

  // Credentials held to some namespaces get a list that is short, not refused: a machine is switched off on this word.
  @Test
  fun aCordonedMachineWhosePodsAreNotAllReadIsNeverSaidToBeEmpty() {
    fun owned(name: String, kind: String) = pod(name, "jupiter", "Running").copy(meta = PodMeta(ownerReferences = listOf(OwnerReference(kind = kind, name = "o"))))
    assertNull(Fleet.leftToDrain(emptyList(), whole = false)?.en())
    assertNull(Fleet.leftToDrain(listOf(owned("cni", "DaemonSet")), whole = false)?.en())
    assertEquals("At least 1 pod left to drain", Fleet.leftToDrain(listOf(owned("web", "ReplicaSet")), whole = false)?.en())
    assertEquals("At least 2 pods left to drain", Fleet.leftToDrain(listOf(owned("web", "ReplicaSet"), owned("api", "ReplicaSet")), whole = false)?.en())
  }

  @Test
  fun aCordonedMachineSaysWhatItStillHolds() {
    fun owned(name: String, kind: String?, status: String = "Running") =
      pod(name, "jupiter", status).copy(meta = PodMeta(ownerReferences = listOfNotNull(kind?.let { OwnerReference(kind = it, name = "o") })))
    val stays = listOf(owned("cni", "DaemonSet"), owned("kube-apiserver-jupiter", "Node"))
    assertEquals("Nothing left to drain: its pods are static or of DaemonSets", Fleet.leftToDrain(stays, whole = true)?.en())
    assertEquals("Nothing left to drain", Fleet.leftToDrain(emptyList(), whole = true)?.en())
    assertEquals("1 pod left to drain", Fleet.leftToDrain(stays + owned("web", "ReplicaSet"), whole = true)?.en())
    val all = stays + owned("web", "ReplicaSet") + owned("lonely", null, "Error") + owned("backup", "Job", "Completed")
    assertEquals("a pod that ended is not counted among those on it", "2 pods left to drain", Fleet.leftToDrain(Fleet.podsOn("jupiter", all), whole = true)?.en())
  }

  @Test
  fun podsInTroubleOnASoundMachineLeaveItFine() {
    val up = Fleet.machine(node("jupiter", "space"), now)
    // A pod that fails, is degraded or waits is the pod's trouble, not the machine's.
    assertEquals(MachineRank.FINE, up.copy(failing = 200).rank)
    assertEquals(MachineRank.FINE, up.copy(degraded = 1).rank)
    assertEquals(MachineRank.FINE, up.copy(pending = 3).rank)
    assertEquals(false, up.copy(failing = 2, pending = 3).trouble)
    // Its own trouble still shows, whatever its pods.
    assertEquals(MachineRank.LOOK, up.copy(failing = 2, cordoned = true).rank)
    assertEquals(MachineRank.FINE, up.rank)
    assertEquals(MachineRank.FINE, up.copy(load1 = 3.0, cpus = 24, link = "up").rank)
  }

  @Test
  fun machinesThatAreDownComeBeforeThoseToLookAt() {
    val loaded = Fleet.machine(node("alpha", "space", cp = true), now).copy(load1 = 96.7, cpus = 24, failing = 2, cordoned = true)
    val silent = Fleet.machine(node("polaris", "space"), now).copy(talosError = raw("no answer in 10 s"))
    val gone = Fleet.machine(node("wasabi", "space", ready = false), now)
    val fine = Fleet.machine(node("beta", "space", cp = true), now)
    assertEquals(listOf("wasabi", "polaris", "alpha", "beta"), Fleet.sites(listOf(fine, loaded, gone, silent)).single().machines.map { it.name })
    // The summary counts what Kubernetes calls ready: a silent Talos API does not take a machine out of it.
    assertEquals(FleetSummary(ready = 3, machines = 4, sites = 1), Fleet.summary(listOf(fine, loaded, gone, silent)))
    val far = Fleet.machine(node("zulu", "zebra", ready = false), now)
    assertEquals(listOf("zebra", "amsterdam"), Fleet.sites(listOf(loaded.copy(zone = "amsterdam"), far)).map { it.name })
  }

  @Test
  fun talosMachinesAreTheAddressableOnesByName() {
    val nodes = listOf(node("wasabi", null, ip = "10.0.0.3"), node("debian", null, os = "Debian GNU/Linux 13", ip = "10.0.0.9"), node("lost", null), node("jupiter", null, ip = "10.0.0.2"))
    assertEquals(listOf("jupiter" to "10.0.0.2", "wasabi" to "10.0.0.3"), Fleet.talosMachines(nodes, now).map { it.name to it.address })
  }

  @Test
  fun aMachineRebootedFromHereIsUnderWayAndNotDown() {
    val machines = Fleet.machines(listOf(node("worker-1", null, ready = false, ip = "10.0.0.5"), node("worker-2", null, ready = false, ip = "10.0.0.6"), node("worker-3", null, ip = "10.0.0.7")), now)
    val sent = now.minusSeconds(60)
    val told = Fleet.withReboots(machines.map { it.copy(talosError = if (it.ready) null else raw("no answer in 10 s")) }, mapOf("10.0.0.5" to sent.toEpochMilli())).associateBy { it.name }
    assertEquals(MachineRank.REBOOTING, told.getValue("worker-1").rank)
    assertEquals(sent, told.getValue("worker-1").rebooting)
    assertEquals(MachineRank.DOWN, told.getValue("worker-2").rank)
    assertEquals(MachineRank.FINE, told.getValue("worker-3").rank)
    // Back, or followed no longer: it is told as it is.
    assertEquals(MachineRank.DOWN, Fleet.withReboots(told.values.toList(), emptyMap()).first { it.name == "worker-1" }.rank)
    // After the machines that need a look, before those as expected.
    assertEquals(listOf("worker-2", "worker-1", "worker-3"), Fleet.worstFirst(told.values.toList()).map { it.name })
  }
}
