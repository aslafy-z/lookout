package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.kube.KubePod

/**
 * The page [log] belongs to, which Back from it lands on: the workload of a merged log, the
 * machine of a Talos log, and for the log of a pod the workload that runs [pod] (a Deployment
 * through its ReplicaSet), the pod itself when it has none or [pod] could not be read. Null for
 * any other page.
 */
fun logOwner(log: NavKey, pod: KubePod? = null): NavKey? =
  when (log) {
    is LogsKey ->
      when {
        log.kind != "Pod" -> ObjectKey(log.kind, log.namespace, log.name)
        pod != null -> pod.workload.let { ObjectKey(it.kind, it.namespace, it.name) }
        else -> ObjectKey("Pod", log.namespace, log.name)
      }
    is TalosLogKey -> MachineKey(log.node, log.machine)
    else -> null
  }

/**
 * [owner], the page [log] belongs to ([logOwner]), goes under it when the log was opened from a
 * list (a tab, Search, a link): Back from the log then lands on that page, and in two panes it is
 * the page beside the list, under a docked log. A log opened from a page keeps that page under it.
 */
fun MutableList<NavKey>.ownerUnder(log: NavKey, owner: NavKey) {
  val at = lastIndexOf(log)
  if (at < 1 || paneOf(this[at - 1]) != Pane.LIST) return
  add(at, owner)
}
