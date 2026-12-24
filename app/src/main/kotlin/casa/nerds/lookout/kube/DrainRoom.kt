package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/** A pod a drain evicts that the scheduler has to place again: what it [asks] for, a slot included, and the [nodes] open to it. */
data class ToPlace(val asks: Map<String, Double>, val nodes: List<String>)

/** How many [pods] of a drain find no room on the other nodes, and the resources they are short [of]. */
data class NoRoom(val pods: Int, val of: List<String>) {
  val words: Txt
    get() = plural(R.plurals.drain_no_room, pods, pods, of.map { if (it == NodeResources.PODS) txt(R.string.drain_no_slot) else raw(it) }.joined(", "))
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
  fun toRead(plan: DrainPlan): Set<String> = plan.rooms.keys.takeIf { it.size <= NODES }.orEmpty()

  /** The pods of [plan] that find no room, from what the pods of each node have [asked] for; null when each finds some, or when a node was not read. */
  fun short(plan: DrainPlan, asked: Map<String, NodeAsks>): NoRoom? {
    val free =
      plan.rooms.mapValues { (node, room) ->
        val there = asked[node] ?: return null
        room.mapValues { (r, given) -> given - if (r == NodeResources.PODS) there.byPod.size.toDouble() else there.total[r] ?: 0.0 }.toMutableMap()
      }
    var pods = 0
    val of = sortedSetOf<String>()
    // Those with the fewest nodes first, then the largest, each where it leaves the least: the tightest way to place them.
    for (pod in plan.toPlace.sortedWith(compareBy<ToPlace> { it.nodes.size }.thenByDescending { it.asks[ContainerResources.MEMORY] ?: 0.0 })) {
      val lacks = pod.nodes.associateWith { node -> pod.asks.filter { (r, ask) -> ask > (free.getValue(node)[r] ?: 0.0) + EPS }.keys }
      val on = lacks.filterValues { it.isEmpty() }.keys.minByOrNull { free.getValue(it)[ContainerResources.MEMORY] ?: 0.0 }
      if (on != null) {
        val left = free.getValue(on)
        for ((r, ask) in pod.asks) left[r] = (left[r] ?: 0.0) - ask
      } else {
        pods++
        of += lacks.values.minByOrNull { it.size }.orEmpty()
      }
    }
    return if (pods > 0) NoRoom(pods, of.toList()) else null
  }

  /** What rounding may add to a sum of requests. */
  private const val EPS = 1e-6
}
