package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.HeldPods
import casa.nerds.lookout.kube.TalosItems
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.lasted
import java.time.Instant

/** What Now says of a node, line by line. */
internal object NodeWords {
  /**
   * Since when it is not ready and, when it was set aside, since when it is cordoned: one cordoned
   * first was switched off by someone. Then why the first to look at of the Talos services of its
   * machine is not healthy, or their names when none says; the workloads that wait for a person to
   * delete a pod on it, and the others it holds pods of.
   */
  fun notReady(item: AttentionItem.NodeNotReady, now: Instant): Txt {
    val node = item.node
    val state = node.notReadySince?.let { txt(R.string.now_node_not_ready_for, lasted(it, now)) } ?: txt(R.string.now_node_not_ready)
    val cordon = if (node.spec.unschedulable) node.cordonedSince?.let { txt(R.string.now_cordoned_for, lasted(it, now)) } ?: txt(R.string.now_cordoned) else null
    val services = item.talosWhy?.let { txt(R.string.now_talos_service_why, it) } ?: item.talosServices.takeIf { it.isNotEmpty() }?.let { TalosItems.told(it, null) }
    return (listOfNotNull(listOfNotNull(state, cordon).joined(" · "), services) + held(item.held)).joined("\n")
  }

  /** A line on the workloads of [held] that are blocked, then one on the others: a DaemonSet, which has a pod on every machine, last. */
  private fun held(held: List<HeldPods>): List<Txt> {
    val blocked = held.filter { it.blocked }.map { it.workload }.distinct().sortedBy { it.name }
    val others = (held.map { it.workload }.distinct() - blocked.toSet()).sortedWith(compareBy({ it.kind == "DaemonSet" }, { it.name }))
    return listOfNotNull(
      blocked.takeIf { it.isNotEmpty() }?.let { plural(R.plurals.now_node_blocks, it.size, names(it)) },
      others.takeIf { it.isNotEmpty() }?.let { txt(R.string.now_node_holds, names(it)) },
    )
  }

  /** The names of [workloads], [NAMED] at most, then how many more. */
  private fun names(workloads: List<WorkloadRef>): Txt {
    val told = workloads.take(NAMED).joinToString { it.name }
    return if (workloads.size > NAMED) txt(R.string.now_argo_objects, told, workloads.size - NAMED) else raw(told)
  }

  private const val NAMED = 3
}
