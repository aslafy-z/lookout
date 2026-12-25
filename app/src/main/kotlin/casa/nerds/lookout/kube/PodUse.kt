package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant

/**
 * What a pod uses of its machine, as the kubelet measures it: its [memory] that cannot be taken
 * back (the working set, which the kernel and the evictions go by), its CPU in [cores], and what
 * it holds on the machine's own [disk] (its containers' writes, its logs, its emptyDirs). It [waits]
 * for some of them. Null is what the kubelet does not say.
 */
data class PodUse(val memory: Double?, val cores: Double?, val disk: Double?, val waits: Waits? = null)

/**
 * What orders the pods of a machine: their state, the one that uses, or waits, the most first, or the one that keeps the
 * most without using it ([PodUses.unused]). Each is shown with what it uses [of] a resource: their memory where the state orders them.
 */
enum class PodSort(private val resource: String, private val asked: String?, private val pressure: String?, val of: (PodUse) -> Double?) {
  STATE("memory", null, null, { it.memory }),
  MEMORY("memory", "memory", "MemoryPressure", { it.memory }),
  CPU("cpu", "cpu", null, { it.cores }),
  DISK("memory", "ephemeral-storage", "DiskPressure", { it.disk }),
  WAITS("", null, null, { it.waits?.most }),
  UNUSED("memory", null, null, { null });

  /** What [use] has of it, in a few characters. */
  fun said(use: PodUse): Txt? = if (this == WAITS) use.waits?.takeIf { it.most >= 1 }?.said else of(use)?.let { raw(ContainerResources.showUse(resource, it)) }

  /** What a pod that has this [use] asks for of the same resource, by its [requests], to compare the two; null where the state orders the pods or the use is not known. */
  fun beside(use: PodUse, requests: PodRequests): AskedFor? {
    val over = over(use, requests) ?: return null
    val request = requests.of[asked] ?: return AskedFor(txt(R.string.machine_pods_asks_none), over > 0)
    return AskedFor(txt(R.string.machine_pods_asks, ContainerResources.showUse(resource, request)), over > 0)
  }

  /** How much more than it asks for a pod uses, below zero when it uses less; null as [beside] is. */
  internal fun over(use: PodUse, requests: PodRequests): Double? = if (asked == null) null else of(use)?.minus(requests.of[asked] ?: 0.0)

  /** Whether a machine under [pressures] evicts pods for what this order is about. */
  fun evicts(pressures: List<String>): Boolean = pressure in pressures

  companion object {
    /** The order to open on: what a machine under pressure is short of, by its [pressures]. */
    fun first(pressures: List<String>): PodSort =
      when {
        "MemoryPressure" in pressures -> MEMORY
        "DiskPressure" in pressures -> DISK
        else -> STATE
      }
  }
}

/** What a pod asks for, in a few characters ([said]), and whether it uses more ([over]). */
data class AskedFor(val said: Txt, val over: Boolean)

/**
 * What the pods of a machine ask for of its [resource] and do not use now: [byPod], by `namespace/name`, the most first,
 * and all of it ([total]) of the [asked] they ask for.
 */
data class UnusedRoom(val resource: String, val byPod: Map<String, Double>, val asked: Double) {
  val total: Double
    get() = byPod.values.sum()

  /** What the pod [name] keeps, in a few characters; null for one that uses all it asks for. */
  fun said(name: String): String? = byPod[name]?.let { ContainerResources.showUse(resource, it) }

  /** What a pod asks for of the same resource, by its [requests]. */
  fun beside(requests: PodRequests): AskedFor =
    AskedFor(requests.of[resource]?.let { txt(R.string.machine_pods_asks, ContainerResources.showUse(resource, it)) } ?: txt(R.string.machine_pods_asks_none), over = false)
}

/** What one answer of a kubelet tells of its [pods], by `namespace/name`, of how full its [disks] are and what fills the main one ([disk]), of what its machine [waits] for and of when it last [started]. */
data class MachineUse(val pods: Map<String, PodUse>, val disk: DiskParts?, val disks: NodeDisks?, val waits: Waits?, val started: Instant? = null)

/** The use of each pod of one machine, from one answer of its kubelet. */
object PodUses {
  /** What the kubelet of [node] says of its pods, of its disks, of what it waits for and of its last start. */
  suspend fun read(kube: KubeClient, node: String): MachineUse = kube.get(VolumeStats.path(node), StatsSummary.serializer()).let { MachineUse(of(it), DiskParts.of(it), NodeDisks.of(it), Waits.of(it.node.cpu, it.node.memory, it.node.io), MachineStart.of(it)) }

  fun of(summary: StatsSummary): Map<String, PodUse> =
    summary.pods.associate { p -> "${p.podRef.namespace}/${p.podRef.name}" to PodUse(p.memory?.workingSetBytes?.toDouble(), p.cpu?.usageNanoCores?.let { it / NANO }, p.ephemeral?.usedBytes?.toDouble(), Waits.of(p.cpu, p.memory, p.io)) }

  /** [pods], in the order of their state, by [sort]: the largest use first, those with none known last. */
  fun sorted(pods: List<PodSummary>, uses: Map<String, PodUse>, sort: PodSort): List<PodSummary> =
    if (sort == PodSort.STATE) pods else pods.sortedByDescending { p -> uses["${p.namespace}/${p.name}"]?.let(sort.of) ?: -1.0 }

  /**
   * What the pods of a machine keep from the others without using it, by what they ask for ([asks]) and their [uses]:
   * of its CPU or its memory, the one they ask for the larger share of the [room] of. Null when they ask for neither.
   */
  fun unused(asks: NodeAsks, uses: Map<String, PodUse>, room: NodeRoom): UnusedRoom? {
    val (resource, of) =
      listOf(ContainerResources.MEMORY to PodUse::memory, ContainerResources.CPU to PodUse::cores)
        .filter { (resource, _) -> room.given(resource) > 0 && (asks.total[resource] ?: 0.0) > 0 }
        .maxByOrNull { (resource, _) -> asks.total.getValue(resource) / room.given(resource) } ?: return null
    val kept = asks.byPod.mapNotNull { (name, requests) -> uses[name]?.let(of)?.let { used -> name to (requests.of[resource] ?: 0.0) - used }?.takeIf { it.second > 0 } }
    return UnusedRoom(resource, kept.sortedByDescending { it.second }.toMap(), asks.total.getValue(resource))
  }

  /** [pods] with those that keep the most of [unused] first; those that use all they ask for, or whose use is not known, last. */
  fun byUnused(pods: List<PodSummary>, unused: UnusedRoom): List<PodSummary> = pods.sortedByDescending { unused.byPod["${it.namespace}/${it.name}"] ?: 0.0 }

  /**
   * [pods] as the kubelet picks the ones to evict when the machine is short of what [sort] orders by: those
   * that use more than they ask for ([asks]) first, then the lowest priority, then the most over what
   * they ask for. The ones whose use or requests are not known come last.
   */
  fun evicted(pods: List<PodSummary>, uses: Map<String, PodUse>, asks: Map<String, PodRequests>, sort: PodSort): List<PodSummary> {
    val (known, others) =
      pods
        .map { p ->
          val at = "${p.namespace}/${p.name}"
          val requests = asks[at]
          Triple(p, uses[at]?.let { use -> requests?.let { sort.over(use, it) } }, requests?.priority ?: 0)
        }
        .partition { (_, over, _) -> over != null }
    return known.sortedWith(compareBy({ (_, over, _) -> over!! <= 0 }, { it.third }, { -it.second!! })).map { it.first } + others.map { it.first }
  }

  private const val NANO = 1e9
}
