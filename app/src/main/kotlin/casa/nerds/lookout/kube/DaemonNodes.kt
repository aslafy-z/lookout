package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** The nodes a DaemonSet makes no pod for. Its counts leave them out: "5 of 5 ready" of a cluster of 6. */
object DaemonNodes {
  /** The taints that come and go with the state of a node. The controller tolerates most of them for the pods of any DaemonSet. */
  private val PASSING =
    setOf("not-ready", "unreachable", "unschedulable", "disk-pressure", "memory-pressure", "pid-pressure", "network-unavailable").map { "node.kubernetes.io/$it" }.toSet()

  /** The [nodes] that hold none of the [pods] of [set] and that its template rules out, each with why; null when there is none. */
  fun leftOut(set: JsonObject, nodes: List<KubeNode>, pods: List<KubePod>): EntryList? {
    val template = set.at("spec", "template") as? JsonObject ?: return null
    val held = pods.mapNotNullTo(HashSet()) { it.spec.nodeName }
    val entries =
      nodes
        .filter { it.metadata.name !in held }
        .mapNotNull { node -> why(template, node)?.let { Entry(node.metadata.name, it, target = Ref("Node", null, node.metadata.name)) } }
        .sortedBy { it.title }
    return if (entries.isEmpty()) null else EntryList("left-out", txt(R.string.list_left_out), entries)
  }

  private fun why(template: JsonObject, node: KubeNode): Txt? {
    val label: (String) -> String? = { node.metadata.labels[it] }
    NodeFit.missing(template, label)?.let { return txt(R.string.left_out_label, it) }
    if (!NodeFit.wanted(template, node.metadata.name, label)) return txt(R.string.left_out_affinity)
    val taints = node.spec.taints.filter { it.keepsOff && it.key !in PASSING && !NodeFit.tolerates(template, it) }
    return if (taints.isEmpty()) null else txt(R.string.left_out_taint, taints.joinToString { it.written })
  }
}
