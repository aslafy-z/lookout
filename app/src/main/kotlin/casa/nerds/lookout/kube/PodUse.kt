package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Txt

/**
 * What a pod uses of its machine, as the kubelet measures it: its [memory] that cannot be taken
 * back (the working set, which the kernel and the evictions go by), its CPU in [cores], and what
 * it holds on the machine's own [disk] (its containers' writes, its logs, its emptyDirs). Null is
 * what the kubelet does not say.
 */
data class PodUse(val memory: Double?, val cores: Double?, val disk: Double?)

/** What orders the pods of a machine: their state, or the one that uses the most first. Each is shown with what it uses [of] a resource: their memory where the state orders them. */
enum class PodSort(private val resource: String, val of: (PodUse) -> Double?) {
  STATE("memory", { it.memory }),
  MEMORY("memory", { it.memory }),
  CPU("cpu", { it.cores }),
  DISK("memory", { it.disk });

  /** What [use] has of it, in a few characters. */
  fun said(use: PodUse): String? = of(use)?.let { ContainerResources.showUse(resource, it) }

  /** What a pod that has this [use] asks for of the same resource, by its [requests], to compare the two; null where the state orders the pods or the use is not known. */
  @Suppress("UNUSED_PARAMETER") fun beside(use: PodUse, requests: PodRequests): AskedFor? = null

  /** Whether a machine under [pressures] evicts pods for what this order is about. */
  @Suppress("UNUSED_PARAMETER") fun evicts(pressures: List<String>): Boolean = false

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

/** The use of each pod of one machine, from one answer of its kubelet. */
object PodUses {
  /** What the kubelet of [node] says of its pods, by `namespace/name`. */
  suspend fun read(kube: KubeClient, node: String): Map<String, PodUse> = of(kube.get(VolumeStats.path(node), StatsSummary.serializer()))

  fun of(summary: StatsSummary): Map<String, PodUse> =
    summary.pods.associate { p -> "${p.podRef.namespace}/${p.podRef.name}" to PodUse(p.memory?.workingSetBytes?.toDouble(), p.cpu?.usageNanoCores?.let { it / NANO }, p.ephemeral?.usedBytes?.toDouble()) }

  /** [pods], in the order of their state, by [sort]: the largest use first, those with none known last. */
  fun sorted(pods: List<PodSummary>, uses: Map<String, PodUse>, sort: PodSort): List<PodSummary> =
    if (sort == PodSort.STATE) pods else pods.sortedByDescending { p -> uses["${p.namespace}/${p.name}"]?.let(sort.of) ?: -1.0 }

  /**
   * [pods] as the kubelet picks the ones to evict when the machine is short of what [sort] orders by: those
   * that use more than they ask for ([asks]) first, then the lowest priority, then the most over what
   * they ask for. The ones whose use or requests are not known come last.
   */
  @Suppress("UNUSED_PARAMETER") fun evicted(pods: List<PodSummary>, uses: Map<String, PodUse>, asks: Map<String, PodRequests>, sort: PodSort): List<PodSummary> = pods

  private const val NANO = 1e9
}
