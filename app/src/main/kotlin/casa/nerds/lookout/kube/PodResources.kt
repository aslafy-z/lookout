package casa.nerds.lookout.kube

/**
 * What a set of pods asks for and may use of one resource, in cores or bytes. [request] is null
 * when no container asks for any. [limit] is null when [unbounded] of the [containers] have none:
 * the sum of the others is then no ceiling.
 */
data class ResourceLevels(val request: Double?, val limit: Double?, val unbounded: Int, val containers: Int) {
  /** Whether a container at least has a limit. */
  val limited: Boolean
    get() = unbounded < containers
}

/** Requests and limits summed from pod specs, for the reference lines of the usage charts. */
object PodResources {

  fun cpu(pods: List<KubePod>): ResourceLevels = of(pods, "cpu", NodeUsageParse::cores)

  fun memory(pods: List<KubePod>): ResourceLevels = of(pods, "memory", NodeUsageParse::bytes)

  /**
   * What the scheduler keeps of CPU for [pods] while they run: their running containers, or the
   * largest init step of a pod where that is more, which stays counted once it ended.
   */
  fun cpuKept(pods: List<KubePod>): Double? = kept(pods, "cpu", NodeUsageParse::cores)

  /** [cpuKept] for memory. */
  fun memoryKept(pods: List<KubePod>): Double? = kept(pods, "memory", NodeUsageParse::bytes)

  private fun kept(pods: List<KubePod>, resource: String, parse: (String) -> Double?): Double? =
    pods.sumOf { pod -> maxOf(of(listOf(pod), resource, parse).request ?: 0.0, if (pod.spec.resources.requests[resource] == null) initStep(pod, resource, parse) else 0.0) }.takeIf { it > 0 }

  /** The largest init step of [pod], with the sidecars started before it and its overhead. */
  private fun initStep(pod: KubePod, resource: String, parse: (String) -> Double?): Double {
    var sidecars = 0.0
    var most = 0.0
    for (c in pod.spec.initContainers) {
      val asked = (c.resources.requests[resource] ?: c.resources.limits[resource])?.let(parse) ?: 0.0
      if (c.restartPolicy == "Always") sidecars += asked else most = maxOf(most, sidecars + asked)
    }
    return if (most > 0) most + (pod.spec.overhead[resource]?.let(parse) ?: 0.0) else 0.0
  }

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
      val overhead = pod.spec.overhead[resource]?.let(parse) ?: 0.0
      request += overhead
      val podLimit = pod.spec.resources.limits[resource]?.let(parse)
      if (podLimit != null) {
        limit += podLimit + overhead
      } else {
        val limits = running.map { it.resources.limits[resource]?.let(parse) }
        unbounded += limits.count { it == null }
        limit += limits.sumOf { it ?: 0.0 } + if (limits.any { it != null }) overhead else 0.0
      }
    }
    return ResourceLevels(request.takeIf { it > 0 }, limit.takeIf { unbounded == 0 && it > 0 }, unbounded, containers)
  }
}
