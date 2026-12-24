package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Instant

/** What Now says of a node, line by line. */
internal object NodeWords {
  @Suppress("UNUSED_PARAMETER")
  fun notReady(item: AttentionItem.NodeNotReady, now: Instant): Txt {
    val services = item.talosServices.takeIf { it.isNotEmpty() }?.let { plural(R.plurals.now_talos_services, it.size, it.joinToString()) }
    return listOfNotNull(txt(R.string.now_node_not_ready), services).joined("\n")
  }
}
