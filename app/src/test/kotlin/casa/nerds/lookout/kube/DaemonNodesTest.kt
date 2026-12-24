package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which machines a DaemonSet leaves out, and why. */
class DaemonNodesTest {
  private fun node(name: String, labels: Map<String, String> = emptyMap(), vararg taints: NodeTaint) = KubeNode(NodeMeta(name, labels), NodeSpec(taints = taints.toList()))

  private fun on(node: String) = KubeClient.json.decodeFromString(KubePod.serializer(), """{"metadata":{"name":"agent-$node","namespace":"shop"},"spec":{"nodeName":"$node"}}""")

  private fun leftOut(spec: String, nodes: List<KubeNode>, vararg held: String): List<String>? =
    DaemonNodes.leftOut(Json.parseToJsonElement("""{"kind":"DaemonSet","spec":{"template":{"spec":{$spec}}}}""").jsonObject, nodes, held.map(::on))?.entries?.map { "${it.title}: ${it.detail?.en()}" }

  private val gpu = NodeTaint("dedicated", "NoSchedule", value = "gpu")

  @Test
  fun aTaintNothingToleratesLeavesItsMachineOut() {
    val nodes = listOf(node("worker-2", emptyMap(), gpu), node("worker-1"), node("control-1", emptyMap(), NodeTaint("node-role.kubernetes.io/control-plane", "NoSchedule")))
    assertEquals(listOf("control-1: Taint node-role.kubernetes.io/control-plane:NoSchedule", "worker-2: Taint dedicated=gpu:NoSchedule"), leftOut("", nodes, "worker-1"))
    assertEquals(listOf("control-1: Taint node-role.kubernetes.io/control-plane:NoSchedule"), leftOut(""""tolerations":[{"key":"dedicated","value":"gpu"}]""", nodes, "worker-1"))
    assertNull("all of them", leftOut(""""tolerations":[{"operator":"Exists"}]""", nodes, "worker-1"))
    assertNull("a pod from before the taint", leftOut("", nodes, "worker-1", "worker-2", "control-1"))
  }

  @Test
  fun aLabelOrAnAffinityLeavesTheOthersOut() {
    val nodes = listOf(node("worker-1", mapOf("disktype" to "ssd")), node("worker-2", mapOf("disktype" to "hdd")), node("worker-3"))
    assertEquals(listOf("worker-2: No label disktype=ssd", "worker-3: No label disktype=ssd"), leftOut(""""nodeSelector":{"disktype":"ssd"}""", nodes))
    val affinity = """"affinity":{"nodeAffinity":{"requiredDuringSchedulingIgnoredDuringExecution":{"nodeSelectorTerms":[{"matchExpressions":[{"key":"disktype","operator":"Exists"}]}]}}}"""
    assertEquals(listOf("worker-3: Not picked by its node affinity"), leftOut(affinity, nodes))
  }

  @Test
  fun aMachineThatIsOnlyDownOrCordonedIsNotLeftOut() {
    val down = node("worker-1", emptyMap(), NodeTaint("node.kubernetes.io/unreachable", "NoSchedule"), NodeTaint("node.kubernetes.io/unschedulable", "NoSchedule"), NodeTaint("example.com/slow", "PreferNoSchedule"))
    assertNull(leftOut("", listOf(down)))
  }
}
