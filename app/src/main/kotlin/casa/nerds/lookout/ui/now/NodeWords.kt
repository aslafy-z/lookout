package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant

/** What Now says of a node, line by line. */
internal object NodeWords {
  /**
   * Since when it is not ready and, when it was set aside, since when it is cordoned: one cordoned
   * first was switched off by someone. Then the Talos services of its machine that are not healthy.
   */
  fun notReady(item: AttentionItem.NodeNotReady, now: Instant): Txt {
    val node = item.node
    val state = node.notReadySince?.let { txt(R.string.now_node_not_ready_for, lasted(it, now)) } ?: txt(R.string.now_node_not_ready)
    val cordon = if (node.spec.unschedulable) node.cordonedSince?.let { txt(R.string.now_cordoned_for, lasted(it, now)) } ?: txt(R.string.now_cordoned) else null
    val services = item.talosServices.takeIf { it.isNotEmpty() }?.let { plural(R.plurals.now_talos_services, it.size, it.joinToString()) }
    return listOfNotNull(listOfNotNull(state, cordon).joined(" · "), services).joined("\n")
  }

  private fun lasted(since: Instant, now: Instant): String = ObjectFacts.age(Duration.between(since, now))
}
