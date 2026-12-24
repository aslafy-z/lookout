package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** What a machine has of each resource ([capacity]), and what of it its pods may have ([allocatable]). */
data class NodeRoom(val capacity: Map<String, Double>, val allocatable: Map<String, Double> = capacity) {
  /** How many of the counted [resource] can be given to pods. */
  fun given(resource: String): Double = allocatable[resource] ?: capacity[resource] ?: 0.0

  /** How many of the counted [resource] the machine has and cannot give. */
  fun broken(resource: String): Double = ((capacity[resource] ?: 0.0) - given(resource)).coerceAtLeast(0.0)
}

/** What one pod asks the scheduler for [of] each resource, and its [priority] over the others. */
data class PodRequests(val of: Map<String, Double>, val priority: Int = 0)

/** What the pods bound to a node ask for of each resource, added up, the pods that ask for one that is counted (a GPU), and what each asks for, by `namespace/name`. */
data class NodeAsks(val total: Map<String, Double>, val holders: Map<String, List<String>>, val byPod: Map<String, PodRequests> = emptyMap())

/** The Resources section of a machine: what it uses, what its pods ask for and what it has. */
object NodeResources {
  const val PODS = "pods"

  /** The memory a machine swapped out: no resource of Kubernetes, told by the machine itself. */
  const val SWAP = ContainerResources.SWAP

  /** What the machine has on its disk, and on that of the images where they have their own: its kubelet tells how full they are. */
  const val DISK = ContainerResources.DISK
  const val IMAGE_DISK = ContainerResources.IMAGE_DISK

  /** How many of the pods that ask for a counted resource are named. */
  private const val NAMED = 3

  fun room(node: JsonObject): NodeRoom = (node["status"] as? JsonObject).let { NodeRoom(amounts(it?.get("capacity")), amounts(it?.get("allocatable"))) }

  /** What [pods], those bound to a node, ask for as the scheduler counts it; one that ended holds nothing. */
  fun asks(pods: List<JsonObject>): NodeAsks {
    val held = pods.filter { it.at("status", "phase").text() !in ENDED }.map { it to requests(it) }
    val total = HashMap<String, Double>()
    val holders = HashMap<String, MutableList<String>>()
    for ((pod, asks) in held) for ((resource, request) in asks.of) {
      total[resource] = (total[resource] ?: 0.0) + request
      if (counted(resource)) holders.getOrPut(resource) { mutableListOf() } += pod.text("metadata", "name").orEmpty()
    }
    return NodeAsks(total, holders, held.associate { (pod, asks) -> "${pod.text("metadata", "namespace")}/${pod.text("metadata", "name")}" to asks })
  }

  /** What [pod] asks for as the scheduler counts it. */
  fun requests(pod: JsonObject): PodRequests {
    val asks = ContainerResources.pod(pod["spec"]).asks.mapNotNull { (resource, ask) -> ask.request?.takeIf { it > 0 }?.let { resource to it } }.toMap()
    return PodRequests(asks, pod.text("spec", "priority")?.toIntOrNull() ?: 0)
  }

  /**
   * A line per resource of [room]: CPU, memory and the [pods] it runs, then what is counted (a
   * GPU, an extended resource), whose use is what its pods asked for, of those that can be given:
   * a broken device, or one whose plugin is gone, is in the capacity only. The [disks] come between
   * the two. [use] is what the machine uses now, null while not known, as [asks], [pods] and [disks].
   */
  fun lines(room: NodeRoom, use: NodeUsage?, pods: Int?, asks: NodeAsks?, disks: NodeDisks? = null): List<ResourceLine> {
    fun line(resource: String, used: Double?, asked: Double? = null) = room.capacity[resource]?.takeIf { it > 0 }?.let { ResourceLine(resource, used, asked, it) }
    val measured = listOf(line(ContainerResources.CPU, use?.cpuCores, asks?.total?.get(ContainerResources.CPU)), line(ContainerResources.MEMORY, use?.memoryBytes, asks?.total?.get(ContainerResources.MEMORY)), line(PODS, pods?.toDouble()))
    val others = room.capacity.keys.filter(::counted).sorted().map { r -> line(r, asks?.let { a -> a.total[r] ?: 0.0 })?.copy(limit = room.given(r), look = room.broken(r) > 0) }
    fun line(resource: String, disk: NodeDisk?) = disk?.let { ResourceLine(resource, it.usedBytes.toDouble(), null, it.capacityBytes.toDouble(), warnFrom = it.warnsAt / 100) }
    return (measured + line(DISK, disks?.main) + line(IMAGE_DISK, disks?.images) + others).filterNotNull()
  }

  /** What [line] of a machine shows, in words: the share in use, what its pods ask for of what they may have, or who asked for what is counted. */
  fun words(line: ResourceLine, room: NodeRoom, asks: NodeAsks?): Txt? {
    if (counted(line.resource)) {
      val broken = room.broken(line.resource).takeIf { it > 0 }?.let { txt(R.string.res_cannot_give, ContainerResources.show(line.resource, it), ContainerResources.show(line.resource, room.capacity.getValue(line.resource))) }
      val asked =
        asks?.holders?.get(line.resource)?.let { holders ->
          val named = holders.take(NAMED).joinToString(", ")
          if (holders.size > NAMED) txt(R.string.res_asked_by_more, named, holders.size - NAMED) else txt(R.string.res_asked_by, named)
        }
      return listOfNotNull(broken, asked).takeIf { it.isNotEmpty() }?.joined(" \u00b7 ")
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

  private val SHARED = setOf(ContainerResources.CPU, ContainerResources.MEMORY, ContainerResources.EPHEMERAL, PODS, SWAP, DISK, IMAGE_DISK)
  private val ENDED = setOf("Succeeded", "Failed")
}
