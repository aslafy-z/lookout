package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What a machine has of each resource ([capacity]), and what of it its pods may have ([allocatable]). */
data class NodeRoom(val capacity: Map<String, Double>, val allocatable: Map<String, Double> = capacity)

/** What the pods bound to a node ask for of each resource, added up, and the pods that ask for one that is counted (a GPU). */
data class NodeAsks(val total: Map<String, Double>, val holders: Map<String, List<String>>)

/** The Resources section of a machine: what it uses, what its pods ask for and what it has. */
object NodeResources {
  const val PODS = "pods"

  /** The memory a machine swapped out: no resource of Kubernetes, told by the machine itself. */
  const val SWAP = ContainerResources.SWAP

  /** How many of the pods that ask for a counted resource are named. */
  private const val NAMED = 3

  fun room(node: JsonObject): NodeRoom = (node["status"] as? JsonObject).let { NodeRoom(amounts(it?.get("capacity")), amounts(it?.get("allocatable"))) }

  /** What [pods], those bound to a node, ask for as the scheduler counts it; one that ended holds nothing. */
  fun asks(pods: List<JsonObject>): NodeAsks {
    val held = pods.filter { (it["status"] as? JsonObject)?.get("phase").text() !in ENDED }.map { p -> (p["metadata"] as? JsonObject)?.get("name").text().orEmpty() to ContainerResources.pod(p["spec"]).asks }
    val total = HashMap<String, Double>()
    val holders = HashMap<String, MutableList<String>>()
    for ((name, asks) in held) for ((resource, ask) in asks) {
      val request = ask.request?.takeIf { it > 0 } ?: continue
      total[resource] = (total[resource] ?: 0.0) + request
      if (counted(resource)) holders.getOrPut(resource) { mutableListOf() } += name
    }
    return NodeAsks(total, holders)
  }

  /**
   * A line per resource of [room]: CPU, memory and the [pods] it runs, then what is counted (a
   * GPU, an extended resource), whose use is what its pods asked for. [use] is what the machine
   * uses now, null while not known, as [asks] and [pods].
   */
  fun lines(room: NodeRoom, use: NodeUsage?, pods: Int?, asks: NodeAsks?): List<ResourceLine> {
    fun line(resource: String, used: Double?, asked: Double? = null) = room.capacity[resource]?.takeIf { it > 0 }?.let { ResourceLine(resource, used, asked, it) }
    val measured = listOf(line(ContainerResources.CPU, use?.cpuCores, asks?.total?.get(ContainerResources.CPU)), line(ContainerResources.MEMORY, use?.memoryBytes, asks?.total?.get(ContainerResources.MEMORY)), line(PODS, pods?.toDouble()))
    val others = room.capacity.keys.filter(::counted).sorted().map { line(it, asks?.let { a -> a.total[it] ?: 0.0 }) }
    return (measured + others).filterNotNull()
  }

  /** What [line] of a machine shows, in words: the share in use, what its pods ask for of what they may have, or who asked for what is counted. */
  fun words(line: ResourceLine, room: NodeRoom, asks: NodeAsks?): Txt? {
    if (counted(line.resource)) {
      val holders = asks?.holders?.get(line.resource) ?: return null
      val named = holders.take(NAMED).joinToString(", ")
      return if (holders.size > NAMED) txt(R.string.res_asked_by_more, named, holders.size - NAMED) else txt(R.string.res_asked_by, named)
    }
    val limit = line.limit ?: return null
    val share = line.ofLimit?.let { txt(R.string.res_share_of, (it * 100).toInt(), ContainerResources.show(line.resource, limit)) }
    val asked =
      line.request?.let { r ->
        val request = ContainerResources.showUse(line.resource, r)
        // What the machine keeps for itself is told where it makes a difference.
        val open = room.allocatable[line.resource]?.let { ContainerResources.showUse(line.resource, it) }
        if (open == null || open == ContainerResources.showUse(line.resource, limit)) txt(R.string.res_pods_ask, request) else txt(R.string.res_pods_ask_of, request, open)
      }
    return listOfNotNull(share, asked).takeIf { it.isNotEmpty() }?.joined(" \u00b7 ")
  }

  /** A resource given in whole units a pod holds alone, none of those a machine shares out or keeps for volumes. */
  private fun counted(resource: String): Boolean = resource !in SHARED && !resource.startsWith("hugepages-") && !resource.startsWith("attachable-volumes")

  private fun amounts(e: JsonElement?): Map<String, Double> = (e as? JsonObject).orEmpty().mapNotNull { (k, v) -> v.text()?.let(ContainerResources::quantity)?.let { k to it } }.toMap()

  private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull

  private val SHARED = setOf(ContainerResources.CPU, ContainerResources.MEMORY, ContainerResources.EPHEMERAL, PODS, SWAP)
  private val ENDED = setOf("Succeeded", "Failed")
}
