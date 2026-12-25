package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** What a pod [asks] of a [resource], and what a machine [has] of it: left, or in all for one that is too small. It is [told] when the machine names the resource, be it to say 0. */
data class Lack(val resource: String, val asks: Double, val has: Double, val told: Boolean = true) {
  /** How much of what is asked is not there, from 0 to 1. */
  val share: Double
    get() = ((asks - has) / asks).coerceIn(0.0, 1.0)
}

/** A [machine] a waiting pod may run on, but for what it [lacks]. */
data class TightMachine(val machine: String, val lacks: List<Lack>)

/** The [machines] a waiting pod may run on, the closest to have room for it first; with [tooSmall] none has it even when empty. */
data class PodRoom(val tooSmall: Boolean, val machines: List<TightMachine>) {
  /** The devices it asks for that none of [machines] has. */
  private val absent: List<String> =
    if (tooSmall) machines.flatMap { it.lacks }.groupBy { it.resource }.filter { (r, lacks) -> PodRooms.isDevice(r) && lacks.size == machines.size && lacks.all { it.has == 0.0 } }.keys.sorted() else emptyList()

  /** What [rows] are, as a title. */
  val title: Txt
    get() =
      when {
        absent.isNotEmpty() -> txt(R.string.pod_room_absent, absent.joinToString())
        tooSmall -> txt(R.string.pod_room_too_small)
        else -> txt(R.string.pod_room_closest)
      }

  /** The closest machines, those short of the same on one row: it opens the machine when it names one. */
  val rows: List<Entry>
    get() =
      machines.groupBy({ m -> m.lacks.map(::said).distinct() }, { it.machine }).entries.take(SHOWN).map { (lacks, names) ->
        Entry(names.take(SHOWN).joinToString(", ") + if (names.size > SHOWN) " +${names.size - SHOWN}" else "", lacks.joined(" \u00b7 "), target = names.singleOrNull()?.let { Ref("Node", null, it) })
      }

  private fun said(l: Lack): Txt {
    if (l.resource == NodeResources.PODS) return txt(R.string.pod_room_no_slot)
    if (l.resource in absent) return txt(if (l.told) R.string.pod_room_none_now else R.string.pod_room_no_plugin)
    val asks = ContainerResources.show(l.resource, l.asks)
    // Rounded, unless what is missing is lost that way.
    val has = ContainerResources.showUse(l.resource, l.has).takeIf { l.has > 0 && it != asks } ?: ContainerResources.show(l.resource, l.has)
    return txt(if (tooSmall) R.string.pod_room_in_all else R.string.pod_room_left, l.resource, asks, has)
  }

  private companion object {
    /** How many rows are shown, and how many machines a row names. */
    const val SHOWN = 3
  }
}

/** Which machines are the closest to take a pod the scheduler finds no room for, and what they are short of. */
object PodRooms {
  /** Whether room is what [pod] waits for, and none is being made for it. */
  fun lacksRoom(pod: KubePod): Boolean {
    val said = pod.status.conditions.firstOrNull { it.type == "PodScheduled" && it.status == "False" }?.message.orEmpty()
    return pod.isUnschedulable && pod.status.nominatedNodeName.isNullOrEmpty() && NO_ROOM.any { it in said }
  }

  /** What each machine of [nodes] that takes [pod], its room aside, has for its pods, by name and resource; none when the [volumes] that may hold it to some of them were not read (null). */
  fun open(pod: JsonObject, nodes: List<JsonObject>, volumes: List<JsonObject>?): Map<String, Map<String, Double>> {
    val takers = Drain.takers(pod, nodes, volumes ?: return emptyMap()).toSet()
    return nodes.filter { it.text("metadata", "name") in takers }.associate { it.text("metadata", "name").orEmpty() to NodeResources.room(it).allocatable }
  }

  /** The machines of [open] whose pods tell what is left there: those large enough for [pod], none when they are too many to read ([DrainRoom.NODES]). */
  fun toRead(pod: JsonObject, open: Map<String, Map<String, Double>>): Set<String> = large(asks(pod), open).keys.takeIf { it.size <= DrainRoom.NODES }.orEmpty()

  /** What [pod] is short of on the machines [open] to it, whose pods [asked] for so much; null when it fits on none of them for another reason, or when they were not read. */
  fun of(pod: JsonObject, open: Map<String, Map<String, Double>>, asked: Map<String, NodeAsks>): PodRoom? {
    val asks = asks(pod)
    if (open.isEmpty()) return null
    val large = large(asks, open)
    if (large.isEmpty()) return PodRoom(tooSmall = true, closest(open.map { (machine, room) -> TightMachine(machine, lacks(asks, room)) }))
    val tight =
      large.mapNotNull { (machine, room) ->
        val there = asked[machine] ?: return@mapNotNull null
        val left = room.mapValues { (r, given) -> (given - if (r == NodeResources.PODS) there.byPod.size.toDouble() else there.total[r] ?: 0.0).coerceAtLeast(0.0) }
        TightMachine(machine, lacks(asks, left)).takeIf { it.lacks.isNotEmpty() }
      }
    return if (tight.isEmpty()) null else PodRoom(tooSmall = false, closest(tight))
  }

  /**
   * What [pod] asks for. A device the scheduler does not name as short is left out: a DeviceClass
   * may give it, and the machines then have none of it to tell.
   */
  private fun asks(pod: JsonObject): Map<String, Double> {
    val said = pod.list("status", "conditions").firstOrNull { it.text("type") == "PodScheduled" }?.text("message").orEmpty()
    val short = SHORT_OF.findAll(said).map { it.groupValues[1] }.toSet()
    return NodeResources.requests(pod).of.filterKeys { !isDevice(it) || it in short } + (NodeResources.PODS to 1.0)
  }

  /** Whether [resource] is an extended one, which a device plugin offers: the others have no slash in their name. */
  fun isDevice(resource: String): Boolean = '/' in resource

  private fun large(asks: Map<String, Double>, open: Map<String, Map<String, Double>>) = open.filterValues { lacks(asks, it).isEmpty() }

  private fun lacks(asks: Map<String, Double>, has: Map<String, Double>): List<Lack> = asks.map { (r, ask) -> Lack(r, ask, has[r] ?: 0.0, told = r in has) }.filter { it.asks > it.has + EPS }

  /** The machines of [tight] that lack the least of what they lack the most, first. */
  private fun closest(tight: List<TightMachine>): List<TightMachine> = tight.sortedWith(compareBy({ m -> m.lacks.maxOf { it.share } }, { it.machine }))

  /** What rounding may add to a sum of requests. */
  private const val EPS = 1e-6

  /** What the scheduler writes of a machine without room. */
  private val NO_ROOM = listOf("Insufficient ", "Too many pods")

  /** A resource it names: "0/3 nodes are available: 3 Insufficient example.com/gpu." */
  private val SHORT_OF = Regex("""Insufficient (\S+?)[.,]?(?=\s|$)""")
}
