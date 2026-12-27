package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.HeldPods
import casa.nerds.lookout.kube.TalosItems
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.few
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.lasted
import java.time.Instant

/** What Now says of a node, line by line. */
internal object NodeWords {
  /**
   * Since when it is not ready and, when it was set aside, since when it is cordoned: one cordoned
   * first was switched off by someone. Then the workloads that wait for a person to delete a pod on
   * it, which a row cut at three lines keeps; why the first to look at of the Talos services of its
   * machine is not healthy, or their names when none says; what else the node reports against
   * itself; and the other workloads it holds pods of.
   */
  fun notReady(item: AttentionItem.NodeNotReady, now: Instant): Txt {
    val node = item.node
    val state = node.notReadySince?.let { txt(R.string.now_node_not_ready_for, lasted(it, now)) } ?: txt(R.string.now_node_not_ready)
    val cordon = if (node.spec.unschedulable) node.cordonedSince?.let { txt(R.string.now_cordoned_for, lasted(it, now)) } ?: txt(R.string.now_cordoned) else null
    val services = item.talosWhy?.let { txt(R.string.now_talos_service_why, it) } ?: item.talosServices.takeIf { it.isNotEmpty() }?.let { TalosItems.told(it, null) }
    val reports = PressureWords.reports(node.problems(now).map { it.told })
    return listOfNotNull(listOfNotNull(state, cordon).joined(" · "), blocked(item.held), services, reports, others(item.held)).joined("\n")
  }

  /** The workloads of [held] that are blocked; null for none. */
  private fun blocked(held: List<HeldPods>): Txt? =
    held.filter { it.blocked }.map { it.workload.name }.distinct().sorted().takeIf { it.isNotEmpty() }?.let { plural(R.plurals.now_node_blocks, it.size, few(it, NAMED)) }

  /** The workloads of [held] that are not: a DaemonSet, which has a pod on every machine, last; null for none. */
  private fun others(held: List<HeldPods>): Txt? {
    val others = held.map { it.workload }.distinct() - held.filter { it.blocked }.map { it.workload }.toSet()
    return others.takeIf { it.isNotEmpty() }?.sortedWith(compareBy({ it.kind == "DaemonSet" }, { it.name }))?.let { txt(R.string.now_node_holds, few(it.map { w -> w.name }, NAMED)) }
  }

  private const val NAMED = 3
}
