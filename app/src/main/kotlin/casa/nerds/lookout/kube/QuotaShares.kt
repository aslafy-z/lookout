package casa.nerds.lookout.kube

/** What the [pods] of one [workload] take of a resource a quota caps: [amount], in the unit of the cap. */
data class QuotaShare(val workload: WorkloadRef, val pods: Int, val amount: String)

/** Who fills a quota, from the specs of the pods of its namespace. */
object QuotaShares {
  /** How many workloads are named. */
  private const val MOST = 5

  /** The resources a quota also caps by their bare name, for their requests. */
  private val BARE = setOf(ContainerResources.CPU, ContainerResources.MEMORY, ContainerResources.EPHEMERAL)

  /** The workloads that take the most of [resource], capped at [hard], the largest first; none for what pods do not take (claims, objects). */
  fun of(resource: String, hard: String, pods: List<KubePod>): List<QuotaShare> =
    pods
      .filter { it.status.phase != "Succeeded" && it.status.phase != "Failed" }
      .groupBy { it.workload }
      .map { (workload, its) -> Triple(workload, its.size, its.sumOf { taken(it, resource) }) }
      .filter { (_, _, amount) -> amount > 0 }
      .sortedWith(compareByDescending<Triple<WorkloadRef, Int, Double>> { it.third }.thenBy { it.first.name })
      .take(MOST)
      .map { (workload, count, amount) -> QuotaShare(workload, count, ContainerResources.inUnitOf(hard, amount, resource.substringAfter('.'))) }

  /** What [pod] takes of [resource], as the API server counts it for a quota: nothing of what is no resource of a pod. */
  private fun taken(pod: KubePod, resource: String): Double =
    if (resource == "pods") 1.0 else capped(resource)?.let { amount(pod, it.resource, if (it.limit) ResourceBounds::limits else ResourceBounds::requests) } ?: 0.0

  /** A [resource] of pods that a quota caps, by their limits ([limit]) or by their requests. */
  internal data class Capped(val resource: String, val limit: Boolean)

  /** What of pods a quota caps under the name [resource]; null when it is none of theirs. */
  internal fun capped(resource: String): Capped? =
    when {
      // Storage is asked for by claims.
      resource == "requests.storage" -> null
      resource.startsWith("limits.") -> Capped(resource.removePrefix("limits."), limit = true)
      resource.startsWith("requests.") -> Capped(resource.removePrefix("requests."), limit = false)
      resource in BARE || resource.startsWith("hugepages-") -> Capped(resource, limit = false)
      else -> null
    }

  /**
   * What the spec of [pod] sets of [resource] in the [side] of its bounds: for the whole pod, or its
   * containers and sidecars added up, or its largest init step with the sidecars started before it
   * when that is more; and the overhead of its runtime class.
   */
  private fun amount(pod: KubePod, resource: String, side: (ResourceBounds) -> Map<String, String>): Double {
    fun of(bounds: ResourceBounds): Double? = side(bounds)[resource]?.let(ContainerResources::quantity)
    var sidecars = 0.0
    var step = 0.0
    for (c in pod.spec.initContainers) {
      val own = of(c.resources) ?: 0.0
      if (c.restartPolicy == "Always") sidecars += own
      step = maxOf(step, if (c.restartPolicy == "Always") sidecars else sidecars + own)
    }
    val running = sidecars + pod.spec.containers.sumOf { of(it.resources) ?: 0.0 }
    val set = of(pod.spec.resources) ?: maxOf(running, step)
    // The overhead raises what is set, and sets nothing itself.
    return if (set > 0) set + (pod.spec.overhead[resource]?.let(ContainerResources::quantity) ?: 0.0) else 0.0
  }
}
