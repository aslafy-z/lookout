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

  private fun because(n: Int, why: String): Txt {
    val taint = TAINT.matchEntire(why)
    return when {
      why.startsWith(LACKS) -> plural(R.plurals.unfit_lacks, n, n, why.removePrefix(LACKS))
      taint != null -> plural(R.plurals.unfit_taint, n, n, listOf(taint.groupValues[1], taint.groupValues[2]).filter { it.isNotEmpty() }.joinToString("="))
      else -> WORDS.firstOrNull { why.startsWith(it.first) }?.let { plural(it.second, n, n) } ?: raw("$n ${why.removePrefix(NODES)}")
    }
  }

  private const val NODES = "node(s) "
  private const val LACKS = "Insufficient "

  private val COUNTED = Regex("^0/(\\d+) nodes are available: (.*)$", RegexOption.DOT_MATCHES_ALL)

  /** What follows the reasons: whether evicting other pods would help. */
  private val AFTER = Regex("\\.\\s+((no new claims to deallocate|still not schedulable), )?preemption: .*$", RegexOption.DOT_MATCHES_ALL)

  /** Between two reasons, each of which starts with its count of nodes. */
  private val REASONS = Regex(", (?=\\d+ )")
  private val NUMBERED = Regex("(\\d{1,9}) (.+)", RegexOption.DOT_MATCHES_ALL)
  private val TAINT = Regex("node\\(s\\) had (?:untolerated )?taint \\{([^:}]+): ?([^}]*)\\}.*")

  /** The scheduler's reasons, by how they begin; the first that fits is taken. */
  private val WORDS =
    listOf(
      "node(s) had untolerated taint" to R.plurals.unfit_taints,
      "node(s) were unschedulable" to R.plurals.unfit_cordoned,
      "node(s) didn't match Pod's node affinity" to R.plurals.unfit_selector,
      "node(s) didn't match pod anti-affinity" to R.plurals.unfit_anti_affinity,
      "node(s) didn't satisfy existing pods anti-affinity" to R.plurals.unfit_kept_away,
      "node(s) didn't match pod affinity" to R.plurals.unfit_affinity,
      "node(s) didn't match pod topology spread constraints (missing required label)" to R.plurals.unfit_spread_label,
      "node(s) didn't match pod topology spread" to R.plurals.unfit_spread,
      "node(s) had volume node affinity conflict" to R.plurals.unfit_volume,
      "node(s) didn't match PersistentVolume's node affinity" to R.plurals.unfit_volume,
      "node(s) didn't have free ports" to R.plurals.unfit_ports,
      "node(s) exceed max volume count" to R.plurals.unfit_volumes,
      "Too many pods" to R.plurals.unfit_pods,
    )
}
