package casa.nerds.lookout.kube

/**
 * What a set of pods asks for and may use of one resource, in cores or bytes. [request] is null
 * when no container asks for any. [limit] is null when [unbounded] of the [containers] have none:
 * the sum of the others is then no ceiling.
 */
data class ResourceLevels(val request: Double?, val limit: Double?, val unbounded: Int, val containers: Int)

/** Requests and limits summed from pod specs, for the reference lines of the usage charts. */
object PodResources {

  fun cpu(pods: List<KubePod>): ResourceLevels = of(pods, "cpu", NodeUsageParse::cores)

  fun memory(pods: List<KubePod>): ResourceLevels = of(pods, "memory", NodeUsageParse::bytes)

  private fun of(pods: List<KubePod>, resource: String, parse: (String) -> Double?): ResourceLevels {
    var request = 0.0
    var limit = 0.0
    var unbounded = 0
    var containers = 0
    // A pod that ended holds nothing.
    for (pod in pods.filter { it.status.phase != "Succeeded" && it.status.phase != "Failed" }) {
      // Init containers that ran to their end hold nothing either; sidecars run with the others.
      val running = pod.spec.containers + pod.spec.initContainers.filter { it.restartPolicy == "Always" }
      containers += running.size
      val podRequest = pod.spec.resources.requests[resource]?.let(parse)
      request += podRequest ?: running.sumOf { it.resources.requests[resource]?.let(parse) ?: 0.0 }
      val podLimit = pod.spec.resources.limits[resource]?.let(parse)
      if (podLimit != null) {
        limit += podLimit
      } else {
        val limits = running.map { it.resources.limits[resource]?.let(parse) }
        unbounded += limits.count { it == null }
        limit += limits.sumOf { it ?: 0.0 }
      }
    }
    return ResourceLevels(request.takeIf { it > 0 }, limit.takeIf { unbounded == 0 && it > 0 }, unbounded, containers)
  }
}
