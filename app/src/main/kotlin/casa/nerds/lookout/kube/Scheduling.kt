package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/** Why no node takes a pod, from what the scheduler writes of it. */
object Scheduling {

  /**
   * [message], "0/6 nodes are available: 3 Insufficient cpu, 3 node(s) had untolerated taint(s). preemption: …", in
   * words: how many nodes there are, then how many of them each reason rules out, the most first. What the
   * scheduler adds on preemption is left out, and a reason Lookout has no words for keeps the scheduler's. A
   * message of another form is given as it came. The conditions of the pod have it whole.
   */
  fun said(message: String): Txt {
    val (total, reasons) = COUNTED.find(message.trim())?.destructured ?: return raw(message)
    val nodes = total.toIntOrNull() ?: return raw(message)
    val told = REASONS.split(AFTER.replace(reasons, "").trim().removeSuffix(".")).filter { it.isNotEmpty() }
    if (told.isEmpty()) return raw(message)
    val counted = told.map { reason -> NUMBERED.matchEntire(reason)?.destructured?.let { (n, why) -> n.toInt() to why } ?: (0 to reason) }
    return listOf(plural(R.plurals.unfit_nodes, nodes, nodes), counted.sortedByDescending { it.first }.map { (n, why) -> if (n == 0) raw(why) else because(n, why) }.joined(", ")).joined(": ")
  }

  /** Whether [message] says that a node was left out for [condition], one of [KubeNode.PRESSURES]. */
  fun waitsFor(message: String, condition: String): Boolean = PRESSURE_TAINTS[condition]?.let { "{$it:" in message } == true

  /** Whether [message] says that a node was left out for not being one the pod asks for. */
  fun asksOthers(message: String): Boolean = "didn't match Pod's node affinity" in message || NARROWED.containsMatchIn(message)

  /** Whether [message] says that a node was left out for a pod it has that the new one keeps from. */
  fun keepsApart(message: String): Boolean = "didn't match pod anti-affinity" in message

  /** Whether [message] says that a node was left out for lacking the pod the new one stays by. */
  fun staysBeside(message: String): Boolean = "didn't match pod affinity" in message

  /** Whether [message] says that a node was left out as the pod would then not be spread as it asks. */
  fun spreads(message: String): Boolean = "didn't match pod topology spread" in message

  /** Whether [message] says that nodes were left out as a port of theirs the pod asks for is taken. */
  fun lacksPort(message: String): Boolean = NO_PORT in message

  private fun because(n: Int, why: String): Txt {
    val taint = TAINT.matchEntire(why)
    val own = taint?.groupValues?.get(1)?.let(OWN_TAINTS::get)
    return when {
      why.startsWith(LACKS) -> plural(R.plurals.unfit_lacks, n, n, why.removePrefix(LACKS))
      own != null -> plural(own, n, n)
      asksOthers(why) -> plural(R.plurals.unfit_selector, n, n)
      taint != null -> plural(R.plurals.unfit_taint, n, n, listOf(taint.groupValues[1], taint.groupValues[2]).filter { it.isNotEmpty() }.joinToString("="))
      else -> WORDS.firstOrNull { why.startsWith(it.first) }?.let { plural(it.second, n, n) } ?: raw("$n ${why.removePrefix(NODES)}")
    }
  }

  private const val NODES = "node(s) "
  private const val LACKS = "Insufficient "
  private const val NO_PORT = "node(s) didn't have free ports"

  private val COUNTED = Regex("^0/(\\d+) nodes are available: (.*)$", RegexOption.DOT_MATCHES_ALL)

  /** What follows the reasons: whether evicting other pods would help. */
  private val AFTER = Regex("\\.\\s+((no new claims to deallocate|still not schedulable), )?preemption: .*$", RegexOption.DOT_MATCHES_ALL)

  /** Between two reasons, each of which starts with its count of nodes. */
  private val REASONS = Regex(", (?=\\d+ )")
  private val NUMBERED = Regex("(\\d{1,9}) (.+)", RegexOption.DOT_MATCHES_ALL)
  private val TAINT = Regex("node\\(s\\) had (?:untolerated )?taint \\{([^:}]+): ?([^}]*)\\}.*")

  /** The taint Kubernetes puts on a node for each pressure its kubelet reports. */
  private val PRESSURE_TAINTS =
    mapOf("DiskPressure" to "node.kubernetes.io/disk-pressure", "MemoryPressure" to "node.kubernetes.io/memory-pressure", "PIDPressure" to "node.kubernetes.io/pid-pressure")

  /** The taints Kubernetes puts on a node by itself, for the state it is in. */
  private val OWN_TAINTS =
    mapOf(
      "node.kubernetes.io/disk-pressure" to R.plurals.unfit_disk,
      "node.kubernetes.io/memory-pressure" to R.plurals.unfit_memory,
      "node.kubernetes.io/pid-pressure" to R.plurals.unfit_processes,
      "node.kubernetes.io/not-ready" to R.plurals.unfit_not_ready,
      "node.kubernetes.io/unreachable" to R.plurals.unfit_unreachable,
      "node.kubernetes.io/network-unavailable" to R.plurals.unfit_network,
      KubeNode.UNSCHEDULABLE_TAINT to R.plurals.unfit_cordoned,
    )

  /** How the affinity of the pod is told where it names nodes, alone or with what else narrows them: "plugin(s) [NodeAffinity VolumeBinding]". */
  private val NARROWED = Regex("didn't satisfy plugin(\\(s\\))? [^.,]*\\bNodeAffinity\\b")

  /** The scheduler's reasons, by how they begin; the first that fits is taken. */
  private val WORDS =
    listOf(
      "node(s) had untolerated taint" to R.plurals.unfit_taints,
      "node(s) were unschedulable" to R.plurals.unfit_cordoned,
      "node(s) didn't match pod anti-affinity" to R.plurals.unfit_anti_affinity,
      "node(s) didn't satisfy existing pods anti-affinity" to R.plurals.unfit_kept_away,
      "node(s) didn't match pod affinity" to R.plurals.unfit_affinity,
      "node(s) didn't match pod topology spread constraints (missing required label)" to R.plurals.unfit_spread_label,
      "node(s) didn't match pod topology spread" to R.plurals.unfit_spread,
      "node(s) had volume node affinity conflict" to R.plurals.unfit_volume,
      "node(s) didn't match PersistentVolume's node affinity" to R.plurals.unfit_volume,
      NO_PORT to R.plurals.unfit_ports,
      "node(s) exceed max volume count" to R.plurals.unfit_volumes,
      "Too many pods" to R.plurals.unfit_pods,
    )
}
