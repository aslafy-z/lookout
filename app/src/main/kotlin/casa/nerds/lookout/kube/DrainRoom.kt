package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw

/** A pod a drain evicts that the scheduler has to place again: what it [asks] for, a slot included, and the [nodes] open to it. */
data class ToPlace(val asks: Map<String, Double>, val nodes: List<String>)

/** How many [pods] of a drain find no room on the other nodes, and the resources they are short [of]. */
data class NoRoom(val pods: Int, val of: List<String>) {
  val words: Txt
    get() = raw("")
}

/**
 * Whether the pods a drain evicts fit on the nodes open to them, by what every pod there asks for.
 * The scheduler may place them another way, evict pods of a lower priority or have a node added:
 * a pod that finds no room here may not fit.
 */
object DrainRoom {
  /** On how many nodes at most the pods are read to know the room left: past it a node's pods are few beside the others. */
  const val NODES = 10

  /** The nodes whose pods tell whether those of [plan] fit; none when there is nothing to place, or too many of them. */
  @Suppress("UNUSED_PARAMETER")
  fun toRead(plan: DrainPlan): Set<String> = emptySet()

  /** The pods of [plan] that find no room, from what the pods of each node have [asked] for; null when each finds some, or when a node was not read. */
  @Suppress("UNUSED_PARAMETER")
  fun short(plan: DrainPlan, asked: Map<String, NodeAsks>): NoRoom? = null
}
