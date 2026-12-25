package casa.nerds.lookout.kube

import casa.nerds.lookout.demo.DemoFleet
import casa.nerds.lookout.store.MachinesView
import java.time.Instant
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FleetGroupsTest {

  private val now = Instant.parse("2026-12-08T12:00:00Z")
  private val json = Json { ignoreUnknownKeys = true }

  private fun node(name: String, labels: Map<String, String> = emptyMap(), ready: Boolean = true, taints: List<String> = emptyList(), pressure: String? = null, cordoned: Boolean = false) =
    KubeNode(
      NodeMeta(name, labels),
      NodeSpec(unschedulable = cordoned, taints = taints.map { NodeTaint(it, "NoSchedule") }),
      NodeStatus(conditions = listOfNotNull(NodeCondition("Ready", if (ready) "True" else "False", "2026-12-08T09:00:00Z"), pressure?.let { NodeCondition(it, "True") })),
    )

  private fun pool(name: String) = mapOf("cloud.google.com/gke-nodepool" to name)

  private val cp = mapOf("node-role.kubernetes.io/control-plane" to "")

  @Test
  fun controlPlanesAreTheFirstGroupWhateverTheGrouping() {
    val nodes =
      listOf(
        node("cp-b", cp + (Fleet.ZONE to "z2")),
        node("w-1", pool("web") + (Fleet.ZONE to "z1")),
        node("w-2", pool("batch") + (Fleet.ZONE to "z2"), ready = false),
        // Older clusters mark it `master`; some only taint it.
        node("cp-a", mapOf("node-role.kubernetes.io/master" to "", Fleet.ZONE to "z1")),
        node("cp-c", mapOf(Fleet.ZONE to "z1"), taints = listOf("node-role.kubernetes.io/control-plane")),
      )
    val machines = Fleet.machines(nodes, now)
    for (grouping in listOf(FleetGrouping.POOL, FleetGrouping.ZONE, FleetGrouping.ROLE)) {
      val groups = Fleet.groups(machines, grouping)
      assertEquals(grouping.name, GroupKind.CONTROL_PLANE, groups.first().kind)
      assertEquals(grouping.name, listOf("cp-a", "cp-b", "cp-c"), groups.first().machines.map { it.name })
      assertTrue(grouping.name, groups.drop(1).none { g -> g.machines.any { it.controlPlane } })
    }
    // The group whose machine is down comes before the one as expected.
    assertEquals(listOf(null, "batch", "web"), Fleet.groups(machines, FleetGrouping.POOL).map { it.name })
    assertEquals(listOf(null, "z2", "z1"), Fleet.groups(machines, FleetGrouping.ZONE).map { it.name })
    // Ungrouped, every machine is in one list, the worst first.
    assertEquals(listOf("w-2", "cp-a", "cp-b", "cp-c", "w-1"), Fleet.groups(machines, FleetGrouping.NONE).single().machines.map { it.name })
  }

  @Test
  fun aManagedClusterHasNoControlPlaneGroup() {
    val machines = Fleet.machines(listOf(node("a", pool("web")), node("b", pool("web")), node("c", pool("batch"))), now)
    assertEquals(listOf(GroupKind.POOL, GroupKind.POOL), Fleet.groups(machines, FleetGrouping.POOL).map { it.kind })
    assertEquals(listOf("batch", "web"), Fleet.groups(machines, FleetGrouping.POOL).map { it.name })
  }

  @Test
  fun aGroupCountsItsReadyMachinesAndTakesTheRankOfItsWorst() {
    val machines = Fleet.machines(listOf(node("a", pool("web")), node("b", pool("web"), ready = false), node("c", pool("web"), pressure = "DiskPressure"), node("d", pool("web"), cordoned = true)), now)
    val group = Fleet.groups(machines, FleetGrouping.POOL).single()
    assertEquals(3, group.ready)
    assertEquals(MachineRank.DOWN, group.worst)
    assertEquals(3, group.troubled)
    val stuck = Fleet.machines(listOf(node("e", pool("web"), pressure = "ReadonlyFilesystem")), now).single()
    assertEquals(listOf("ReadonlyFilesystem"), stuck.reports)
    assertEquals(MachineRank.LOOK, stuck.rank)
    // A machine under pressure answers and needs a look.
    assertEquals(MachineRank.LOOK, machines.first { it.name == "c" }.rank)
    assertEquals(listOf("b", "c", "d", "a"), group.machines.map { it.name })
  }

  @Test
  fun machinesNothingGroupsComeLastAndRolesGroupTheOthers() {
    val machines = Fleet.machines(listOf(node("jupiter"), node("a", pool("web")), node("store-1", mapOf("node-role.kubernetes.io/storage" to "")), node("store-2", mapOf("node-role.kubernetes.io/storage" to ""))), now)
    assertEquals(listOf("store", "web", null), Fleet.groups(machines, FleetGrouping.POOL).map { it.name })
    assertEquals(listOf("storage", null), Fleet.groups(machines, FleetGrouping.ROLE).map { it.name })
  }

  @Test
  fun theGroupingIsByPoolWhenPoolsTellTheMachinesApart() {
    fun grouping(vararg nodes: KubeNode) = Fleet.grouping(Fleet.machines(nodes.toList(), now))
    assertEquals(FleetGrouping.POOL, grouping(node("a", pool("web")), node("b", pool("batch"))))
    // One pool tells nothing; zones do.
    assertEquals(FleetGrouping.ZONE, grouping(node("a", pool("web") + (Fleet.ZONE to "z1")), node("b", pool("web") + (Fleet.ZONE to "z2"))))
    assertEquals(FleetGrouping.POOL, grouping(node("a", pool("web")), node("b", pool("web"))))
    // Neither: the roles at least set the control planes apart.
    assertEquals(FleetGrouping.ROLE, grouping(node("jupiter"), node("saturn"), node("polaris", cp)))
  }

  @Test
  fun aSmallClusterKeepsItsCardsAndALargeOneFoldsWhatIsAsExpected() {
    assertEquals(false, FleetLayout.compact(6))
    assertEquals(false, FleetLayout.compact(12))
    assertTrue(FleetLayout.compact(13))
    // The person's choice wins over the number of machines.
    assertTrue(FleetLayout.compact(3, FleetList.ROWS))
    assertEquals(false, FleetLayout.compact(40, FleetList.CARDS))

    val web = (1..30).map { node("web-$it", pool("web")) }
    val batch = (1..30).map { node("batch-$it", pool("batch"), ready = it != 4) }
    val tiny = listOf(node("gpu-1", pool("gpu"), cordoned = true), node("gpu-2", pool("gpu")), node("gpu-3", pool("gpu")))
    val machines = Fleet.machines(web + batch + tiny, now)
    val groups = Fleet.groups(machines, FleetGrouping.POOL).associateBy { it.name }
    // As expected: its header alone.
    assertEquals(Fold.FOLDED, FleetLayout.fold(groups.getValue("web"), machines.size))
    // In trouble: the machine that is down, and a line for the 29 others.
    assertEquals(Fold.TROUBLE, FleetLayout.fold(groups.getValue("batch"), machines.size))
    assertEquals(listOf("batch-4"), FleetLayout.shown(groups.getValue("batch"), Fold.TROUBLE).map { it.name })
    // In trouble with few others: all of it.
    assertEquals(Fold.OPEN, FleetLayout.fold(groups.getValue("gpu"), machines.size))
    // A grid shows every group.
    assertEquals(Fold.OPEN, FleetLayout.fold(groups.getValue("web"), machines.size, grid = true))
    // Up to 20 machines every group is open.
    val few = Fleet.machines(web.take(15), now)
    assertEquals(Fold.OPEN, FleetLayout.fold(Fleet.groups(few, FleetGrouping.POOL).single(), few.size))
    assertEquals(emptyList<FleetMachine>(), FleetLayout.shown(groups.getValue("web"), Fold.FOLDED))
  }

  @Test
  fun theLabelChosenForTheClusterNamesThePools() {
    val nodes = listOf(node("a", pool("web") + ("team" to "payments")), node("b", pool("web") + ("team" to "search")))
    assertEquals(listOf("web"), Fleet.groups(Fleet.machines(nodes, now), FleetGrouping.POOL).map { it.name })
    assertEquals(listOf("payments", "search"), Fleet.groups(Fleet.machines(nodes, now, "team"), FleetGrouping.POOL).map { it.name })
  }

  @Test
  fun theLabelChosenForTheClusterDecidesTheGroupsOverTheZones() {
    val arch = "kubernetes.io/arch"
    // Six machines in five zones: the two values of the chosen label outrank them.
    val nodes =
      listOf(
        node("cp-1", cp + (Fleet.ZONE to "z1") + (arch to "amd64")),
        node("w-1", mapOf(Fleet.ZONE to "z1", arch to "amd64")),
        node("w-2", mapOf(Fleet.ZONE to "z2", arch to "amd64")),
        node("w-3", mapOf(Fleet.ZONE to "z3", arch to "amd64")),
        node("w-4", mapOf(Fleet.ZONE to "z4", arch to "arm64")),
        node("w-5", mapOf(Fleet.ZONE to "z5", arch to "amd64")),
      )
    val zoned = Fleet.machines(nodes, now)
    assertEquals(FleetGrouping.ZONE, Fleet.grouping(zoned))
    assertEquals(listOf("z1", "z2", "z3", "z4", "z5"), Fleet.sites(zoned).map { it.name })
    assertEquals(FleetSummary(ready = 6, machines = 6, sites = 5), Fleet.summary(zoned))

    val labelled = Fleet.machines(nodes, now, arch)
    assertEquals(FleetGrouping.POOL, Fleet.grouping(labelled))
    assertEquals(listOf("amd64", "arm64"), Fleet.groups(labelled, FleetGrouping.POOL).drop(1).map { it.name })
    // A small cluster keeps its cards, under the values of the label.
    val cards = Fleet.sites(labelled)
    assertEquals(listOf("amd64", "arm64"), cards.map { it.name })
    assertTrue(cards.all { it.pool })
    assertEquals(listOf("cp-1", "w-1", "w-2", "w-3", "w-5"), cards.first().machines.map { it.name })
    assertEquals(FleetSummary(ready = 6, machines = 6, sites = 5, label = arch, values = 2), Fleet.summary(labelled))

    // One value alone still groups by it.
    val one = Fleet.machines(nodes.filter { it.metadata.name != "w-4" }, now, arch)
    assertEquals(FleetGrouping.POOL, Fleet.grouping(one))
    assertEquals(listOf("amd64"), Fleet.sites(one).map { it.name })
  }

  @Test
  fun machinesWithoutTheChosenLabelShareOneGroupWhateverElseNamesThem() {
    val arch = "kubernetes.io/arch"
    val nodes =
      listOf(
        node("w-1", mapOf(arch to "amd64")),
        node("w-2", mapOf(arch to "arm64")),
        // No label, an empty value, and a provider pool named like a value of the label: none is of the label.
        node("gpu-1"),
        node("gpu-2", mapOf(arch to "")),
        node("edge-1", pool("amd64")),
      )
    val machines = Fleet.machines(nodes, now, arch)
    val cards = Fleet.sites(machines)
    assertEquals(listOf("amd64", "arm64", null), cards.map { it.name })
    assertEquals(listOf("w-1"), cards[0].machines.map { it.name })
    assertEquals(listOf("edge-1", "gpu-1", "gpu-2"), cards[2].machines.map { it.name })
    assertEquals(listOf("amd64", "arm64", null), Fleet.groups(machines, FleetGrouping.POOL).map { it.name })
    assertEquals(FleetSummary(ready = 5, machines = 5, sites = 0, label = arch, values = 2), Fleet.summary(machines))
    // Search names the same pools as the cards.
    val pools = NodePools.of(nodes.map { PoolSubject(it.metadata.name, it.metadata.labels) }, arch)
    assertEquals(mapOf("w-1" to "amd64", "w-2" to "arm64"), pools.mapValues { it.value.name })
    // A label no node carries leaves the pools to Lookout.
    assertEquals("amd64", NodePools.of(nodes.map { PoolSubject(it.metadata.name, it.metadata.labels) }, "team")["edge-1"]?.name)
  }

  @Test
  fun aLabelOnlyTheControlPlanesCarryLeavesThePoolsToLookout() {
    val rke = "node-role.kubernetes.io/controlplane"
    val nodes =
      listOf(
        node("cp-1", mapOf(rke to "true", Fleet.ZONE to "z1")),
        node("cp-2", mapOf(Fleet.ZONE to "z2"), taints = listOf("node-role.kubernetes.io/control-plane")),
        node("w-1", pool("a") + (Fleet.ZONE to "z1")),
        node("w-2", pool("b") + (Fleet.ZONE to "z2")),
      )
    val machines = Fleet.machines(nodes, now, rke)
    // The workers keep their pools, and the tab groups by them as without the label.
    assertEquals(mapOf("w-1" to "a", "w-2" to "b"), machines.filter { !it.controlPlane }.associate { it.name to it.pool?.name })
    assertTrue(machines.none { it.pool?.source == PoolSource.CHOSEN })
    assertEquals(FleetGrouping.POOL, Fleet.grouping(machines))
    assertEquals(listOf("z1", "z2"), Fleet.sites(machines).map { it.name })
    assertTrue(Fleet.sites(machines).none { it.pool })
    assertEquals(null, Fleet.summary(machines).label)
    // Search: the same pools, the label taken into account only when a worker carries it.
    val subjects = nodes.map { PoolSubject(it.metadata.name, it.metadata.labels, it.metadata.annotations, it.isControlPlane) }
    assertEquals("a", NodePools.of(subjects, rke)["w-1"]?.name)
    assertEquals(PoolSource.LABEL, NodePools.of(subjects, rke)["w-2"]?.source)
    // A cluster of control planes alone (kind, a single Talos node) still groups by the label.
    val alone = Fleet.machines(nodes.take(1), now, rke)
    assertEquals(listOf("true"), Fleet.sites(alone).map { it.name })
  }

  @Test
  fun aLabelOnlyTheControlPlanesCarryLeavesTheGroupingToTheWorkers() {
    val nodes =
      listOf(
        node("cp-1", cp + ("team" to "core")),
        node("w-1", mapOf(Fleet.ZONE to "z1")),
        node("w-2", mapOf(Fleet.ZONE to "z2")),
      )
    assertEquals(FleetGrouping.ZONE, Fleet.grouping(Fleet.machines(nodes, now, "team")))
  }

  @Test
  fun theMadeUpFleetOfTheDemoHasItsPoolsItsZonesAndItsTrouble() {
    for (count in listOf(194, 494)) {
      val nodes = DemoFleet.nodes(count, now).map { json.decodeFromJsonElement(KubeNode.serializer(), it) }
      assertEquals(count, nodes.size)
      assertEquals(count, nodes.map { it.metadata.name }.distinct().size)
      val machines = Fleet.machines(nodes, now)
      assertEquals(setOf("rack-a", "rack-b", "rack-c"), machines.mapNotNull { it.zone }.toSet())
      val groups = Fleet.groups(machines, FleetGrouping.POOL)
      // The groups in trouble first, the worst of them at the top.
      assertEquals(listOf("batch", "general", "storage", "gpu", "ingress"), groups.map { it.name })
      assertEquals(listOf(MachineRank.DOWN, MachineRank.LOOK, MachineRank.LOOK, MachineRank.FINE, MachineRank.FINE), groups.map { it.worst })
      assertEquals(count - 2, machines.count { it.ready })
      assertTrue(machines.none { it.controlPlane || it.runsTalos })
    }
    // The same at every run, and none when none is asked for.
    assertEquals(DemoFleet.nodes(194, now), DemoFleet.nodes(194, now))
    assertEquals(0, DemoFleet.nodes(0, now).size)
  }

  @Test
  fun aViewIsKeptAsItWasChosen() {
    for (view in listOf(MachinesView(), MachinesView(FleetGrouping.ZONE), MachinesView(grid = true), MachinesView(FleetGrouping.NONE, true, "example.com/node-pool"), MachinesView(poolLabel = "team"))) {
      assertEquals(view, MachinesView.read(view.stored))
    }
    assertEquals(MachinesView(), MachinesView.read("SOMETHING\nelse"))
  }
}
