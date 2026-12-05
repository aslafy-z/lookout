package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FleetTest {

  private val now = Instant.parse("2026-12-05T12:00:00Z")

  private fun node(name: String, zone: String?, ready: Boolean = true, cp: Boolean = false) =
    KubeNode(
      NodeMeta(name, buildMap { zone?.let { put(Fleet.ZONE, it) }; if (cp) put("node-role.kubernetes.io/control-plane", "") }),
      NodeSpec(),
      NodeStatus(
        conditions = listOf(NodeCondition("Ready", if (ready) "True" else "False", "2026-12-05T09:00:00Z")),
        nodeInfo = NodeSystemInfo("Talos (v1.14.7)", "v1.36.4"),
        allocatable = mapOf("cpu" to "11950m", "memory" to "65126512Ki", "pods" to "110"),
      ),
    )

  private fun pod(name: String, node: String?, status: String) = PodSummary("ns", name, node, status, 1, 1, 0)

  @Test
  fun aMachineReadsItsNode() {
    val m = Fleet.machine(node("wasabi", "space", ready = false), now)
    assertEquals(Duration.ofHours(3), m.notReadyFor)
    assertEquals("12 cores", m.cpu)
    assertEquals("62.1 GiB", m.memory)
    assertEquals(110, m.maxPods)
    assertTrue(m.down)
  }

  @Test
  fun podsAreCountedPerMachine() {
    val m = Fleet.withPods(Fleet.machine(node("jupiter", "space"), now), listOf(pod("a", "jupiter", "Running"), pod("b", "jupiter", "CrashLoopBackOff"), pod("c", "jupiter", "Pending"), pod("d", "jupiter", "Completed"), pod("e", "polaris", "Running")))
    assertEquals(3, m.pods)
    assertEquals(1, m.failing)
    assertEquals(1, m.pending)
    assertEquals(listOf("b", "c"), m.troubled.map { it.name })
  }

  @Test
  fun troubledSitesAndMachinesComeFirst() {
    val ms = listOf(Fleet.machine(node("polaris", "amsterdam", cp = true), now), Fleet.machine(node("jupiter", "space"), now), Fleet.machine(node("wasabi", "space", ready = false), now), Fleet.machine(node("loose", null), now))
    val sites = Fleet.sites(ms)
    assertEquals(listOf("space", "amsterdam", null), sites.map { it.zone })
    assertEquals(listOf("wasabi", "jupiter"), sites[0].machines.map { it.name })
    val s = Fleet.summary(ms, listOf(pod("x", null, "Pending"), pod("y", "polaris", "Running")))
    assertEquals(FleetSummary(ready = 3, machines = 4, sites = 2, pods = 2, notClean = 1, unscheduled = 1), s)
  }
}
