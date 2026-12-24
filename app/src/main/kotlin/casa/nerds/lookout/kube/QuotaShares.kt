package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonObject

/**
 * What the [pods] of one [workload] take of a resource a quota caps: [amount], in the unit of the
 * cap. For a cap on claims, [workload] is one of them, [amount] the storage it asks for and [pods]
 * how many use it, null when that is not known.
 */
data class QuotaShare(val workload: WorkloadRef, val pods: Int?, val amount: String)

/** Who fills a quota, from the specs of the pods and of the claims of its namespace. */
object QuotaShares {
  /** How many workloads or claims are named. */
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

  /**
   * The [claims] that take the most of [resource], capped at [hard], the largest first, each with
   * how many of [pods] use it. A cap on their number names those that no pod uses, as every claim
   * takes the same of it. None for what claims do not take.
   */
  fun claims(resource: String, hard: String, claims: List<JsonObject>, pods: List<KubePod>?): List<QuotaShare> {
    val cap = claimCap(resource) ?: return emptyList()
    val running = pods?.filter { it.status.phase != "Succeeded" && it.status.phase != "Failed" }
    return claims
      .filter { cap.storageClass == null || storageClass(it) == cap.storageClass }
      .map { c -> Triple(c, running?.count { uses(it, c) }, c.text("spec", "resources", "requests", "storage")?.let(::quantity) ?: 0.0) }
      .filter { (_, users, _) -> !cap.count || users == 0 }
      .sortedWith(compareByDescending<Triple<JsonObject, Int?, Double>> { it.third }.thenBy { it.first.text("metadata", "name") })
      .take(MOST)
      .map { (claim, users, size) ->
        val ref = WorkloadRef("PersistentVolumeClaim", claim.text("metadata", "namespace").orEmpty(), claim.text("metadata", "name").orEmpty())
        QuotaShare(ref, users, if (cap.count) ContainerResources.show(STORAGE, size) else ContainerResources.inUnitOf(hard, size, STORAGE))
      }
  }

  /** Whether claims are what a quota caps under the name [resource]. */
  internal fun ofClaims(resource: String): Boolean = claimCap(resource) != null

  /** A cap on the claims of [storageClass], of any when null: on how many there are ([count]), or on the storage they ask for. */
  private class ClaimCap(val storageClass: String?, val count: Boolean)

  private fun claimCap(resource: String): ClaimCap? {
    val storageClass = resource.substringBefore(OF_CLASS, "").ifEmpty { null }
    return when (resource.substringAfter(OF_CLASS)) {
      "requests.storage" -> ClaimCap(storageClass, count = false)
      "persistentvolumeclaims", "count/persistentvolumeclaims" -> ClaimCap(storageClass, count = true)
      else -> null
    }
  }

  /** The class [claim] names, by its annotation of old first, as the API server reads it. */
  private fun storageClass(claim: JsonObject): String? = claim.text("metadata", "annotations", "volume.beta.kubernetes.io/storage-class") ?: claim.text("spec", "storageClassName")

  /** Whether [pod] uses [claim]: it names it as a volume, or the claim was made for it (an ephemeral volume). */
  private fun uses(pod: KubePod, claim: JsonObject): Boolean =
    pod.spec.volumes.any { it.persistentVolumeClaim?.claimName == claim.text("metadata", "name") } ||
      claim.list("metadata", "ownerReferences").any { it.text("kind") == "Pod" && it.text("name") == pod.metadata.name }

  /** What stands between a storage class and what a quota caps of its claims. */
  private const val OF_CLASS = ".storageclass.storage.k8s.io/"
  private const val STORAGE = "storage"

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
