package casa.nerds.lookout.kube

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

/** The use of each pod of one machine, from one answer of its kubelet. */
object PodUses {
  /** What the kubelet of [node] says of its pods, by `namespace/name`. */
  suspend fun read(kube: KubeClient, node: String): Map<String, PodUse> = of(kube.get(VolumeStats.path(node), StatsSummary.serializer()))

  fun of(summary: StatsSummary): Map<String, PodUse> =
    summary.pods.associate { p -> "${p.podRef.namespace}/${p.podRef.name}" to PodUse(p.memory?.workingSetBytes?.toDouble(), p.cpu?.usageNanoCores?.let { it / NANO }, p.ephemeral?.usedBytes?.toDouble()) }

  /** [pods], in the order of their state, by [sort]: the largest use first, those with none known last. */
  fun sorted(pods: List<PodSummary>, uses: Map<String, PodUse>, sort: PodSort): List<PodSummary> =
    if (sort == PodSort.STATE) pods else pods.sortedByDescending { p -> uses["${p.namespace}/${p.name}"]?.let(sort.of) ?: -1.0 }

  private const val NANO = 1e9
}
