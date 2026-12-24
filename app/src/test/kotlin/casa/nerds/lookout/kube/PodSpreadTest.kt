package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where the copies of a workload run, by its pods and the machines of the cluster. */
class PodSpreadTest {
  private fun pod(node: String?, phase: String = "Running", deleted: String? = null) = KubePod(metadata = PodMeta(name = "web", deletionTimestamp = deleted), spec = PodSpec(nodeName = node), status = PodStatus(phase = phase))

  private fun node(name: String, zone: String? = null) = KubeNode(metadata = NodeMeta(name = name, labels = zone?.let { mapOf("topology.kubernetes.io/zone" to it) }.orEmpty()))

  private fun spread(pods: List<KubePod>, vararg nodes: KubeNode) = PodSpread.of(pods, nodes.toList())?.let { it.said.en() to it.narrow }

  @Test
  fun copiesOnOneMachineNameIt() {
    val cluster = arrayOf(node("n1"), node("n2"))
    assertEquals("only n1" to true, spread(listOf(pod("n1"), pod("n1"), pod("n1")), *cluster))
    assertEquals("2 machines" to false, spread(listOf(pod("n1"), pod("n1"), pod("n2")), *cluster))
    assertEquals("the machines were not read", "only n1" to true, spread(listOf(pod("n1"), pod("n1"))))
  }

  @Test
  fun zonesAreToldWhereTheClusterHasSeveral() {
    val pods = listOf(pod("n1"), pod("n2"))
    assertEquals("2 machines · only a" to true, spread(pods, node("n1", "a"), node("n2", "a"), node("n3", "b")))
    assertEquals("2 machines · 2 zones" to false, spread(pods, node("n1", "a"), node("n2", "b")))
    assertEquals("one zone for all", "2 machines" to false, spread(pods, node("n1", "a"), node("n2", "a")))
    assertEquals("a machine without a zone", "2 machines" to false, spread(pods, node("n1", "a"), node("n2"), node("n3", "b")))
  }

  @Test
  fun nothingIsSaidWithoutTwoCopiesOrTwoMachines() {
    val cluster = arrayOf(node("n1"), node("n2"))
    assertEquals(null, spread(listOf(pod("n1")), *cluster))
    assertEquals("the others end, or have not started", null, spread(listOf(pod("n1"), pod("n1", deleted = "2026-12-24T20:00:00Z"), pod("n1", phase = "Succeeded"), pod(null, phase = "Pending")), *cluster))
    assertEquals("nowhere else to run", null, spread(listOf(pod("n1"), pod("n1")), node("n1")))
  }
}
