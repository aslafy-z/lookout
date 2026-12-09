package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.kube.KubePod

/**
 * The page the log of [pod] belongs to, which Back from it lands on: the workload that runs it
 * (a Deployment through its ReplicaSet), the pod itself when it has none.
 */
fun logOwner(pod: KubePod): ObjectKey = pod.workload.let { ObjectKey(it.kind, it.namespace, it.name) }

/**
 * A log handed to `navigate` with the page it belongs to ([owner]), by an opener that knows that
 * page. It is never on the back stack itself: [push] puts [log] there, over [owner] when
 * [ownerGoesUnder].
 */
data class OwnedLog(val log: NavKey, val owner: NavKey) : NavKey

/**
 * Whether [owner] goes under its log when the log is opened from [opener]: only from a list (a
 * tab, Search), so a log opened from a page (its pod, a ReplicaSet) goes back to that page.
 * Back to the owner from anywhere would read `opener != owner`.
 */
@Suppress("UNUSED_PARAMETER")
fun ownerGoesUnder(opener: NavKey, owner: NavKey): Boolean = paneOf(opener) == Pane.LIST

/** What [target] puts on top of the stack: the log of an [OwnedLog]. */
val NavKey.opened: NavKey
  get() = if (this is OwnedLog) log else this

/**
 * [target] opens over the top. An [OwnedLog] is decided once, here, as it opens: its owner goes
 * under it or never does, whatever the stack does after.
 */
fun MutableList<NavKey>.push(target: NavKey) {
  if (target is OwnedLog) {
    if (lastOrNull()?.let { ownerGoesUnder(it, target.owner) } == true) add(target.owner)
    add(target.log)
  } else add(target)
}
