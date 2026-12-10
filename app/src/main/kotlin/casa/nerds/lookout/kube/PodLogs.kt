package casa.nerds.lookout.kube

/** What a container is to its pod, as the log view marks it. */
enum class ContainerRole {
  REGULAR,

  /** An init container that keeps running next to the others (restartPolicy Always). */
  SIDECAR,

  /** An init container that runs to its end before the others start. */
  INIT,

  /** An ephemeral container added to debug the pod. */
  DEBUG,
}

data class LogContainer(val name: String, val role: ContainerRole)

/** The container a log opens on, null to let the log view pick, and whether it opens on the run before the current one. */
data class LogTarget(val container: String?, val previous: Boolean)

/** How a log of pods opens: on every container ([all]), else on [container] alone (null: the kubelet picks the only one). */
data class LogOpening(val all: Boolean, val container: String?)

/** Which containers of pods have a log to read, and which one a log opens on. */
object PodLogs {

  /**
   * Every container of [pods] by name: the regular ones, the sidecars, the init containers, then
   * the debug ones. Pods of one workload share their spec, but each has its own debug containers.
   */
  fun containers(pods: List<KubePod>): List<LogContainer> {
    val byRole = ContainerRole.entries.associateWith { LinkedHashSet<String>() }
    for (p in pods) {
      p.spec.containers.forEach { byRole.getValue(ContainerRole.REGULAR) += it.name }
      p.spec.initContainers.forEach { byRole.getValue(if (it.restartPolicy == "Always") ContainerRole.SIDECAR else ContainerRole.INIT) += it.name }
      p.spec.ephemeralContainers.forEach { byRole.getValue(ContainerRole.DEBUG) += it.name }
    }
    val seen = HashSet<String>()
    return ContainerRole.entries.flatMap { role -> byRole.getValue(role).filter { seen.add(it) }.map { LogContainer(it, role) } }
  }

  /** The containers of [pods] that ran before their current run, init containers and sidecars included: only they have a previous run to read. */
  fun restarted(pods: List<KubePod>): Set<String> = pods.flatMap(::statuses).filter(::ranBefore).mapTo(HashSet()) { it.name }

  /**
   * The container a log of [pods] opens on: an init container that fails (the pod shows
   * Init:CrashLoopBackOff or Init:Error), else any container that fails, else the init
   * container the pod waits on, else the one that restarted most, else the first regular one.
   * Null when the pods tell no container (a pod read as a table line).
   */
  fun pick(pods: List<KubePod>): String? {
    val init = pods.flatMap { p -> p.status.initContainerStatuses }.filter { it.name.isNotEmpty() }
    pods.firstNotNullOfOrNull { p -> p.status.initContainerStatuses.firstOrNull { it.name.isNotEmpty() && failing(p, it) } }?.let { return it.name }
    pods.firstNotNullOfOrNull { p -> statuses(p).firstOrNull { failing(p, it) } }?.let { return it.name }
    val sidecars = pods.flatMapTo(HashSet()) { it.spec.sidecars }
    init.firstOrNull { it.name !in sidecars && it.state.running != null }?.let { return it.name }
    pods.flatMap(::statuses).filter { it.restartCount > 0 }.maxByOrNull { it.restartCount }?.let { return it.name }
    return pods.firstNotNullOfOrNull { it.spec.containers.firstOrNull()?.name } ?: pods.firstNotNullOfOrNull { p -> statuses(p).firstOrNull()?.name }
  }

  /**
   * The container of [pods] that needs a look, which a log opens on alone: an init container that
   * fails, else any container that fails, else the init container the pods wait on. Null when
   * none stands out.
   */
  fun focus(pods: List<KubePod>): String? {
    pods.firstNotNullOfOrNull { p -> p.status.initContainerStatuses.firstOrNull { it.name.isNotEmpty() && failing(p, it) } }?.let { return it.name }
    pods.firstNotNullOfOrNull { p -> statuses(p).firstOrNull { failing(p, it) } }?.let { return it.name }
    val sidecars = pods.flatMapTo(HashSet()) { it.spec.sidecars }
    return pods.flatMap { p -> p.status.initContainerStatuses }.firstOrNull { it.name.isNotEmpty() && it.name !in sidecars && it.state.running != null }?.name
  }

  /**
   * The container [pods] name as the one to read ([DEFAULT_CONTAINER]), when they have it. A
   * service mesh names the application this way, so that its proxy's access log stays out.
   */
  fun named(pods: List<KubePod>): String? =
    pods.firstNotNullOfOrNull { p -> p.metadata.annotations[DEFAULT_CONTAINER]?.takeIf { name -> p.spec.containers.any { it.name == name } || p.spec.initContainers.any { it.name == name } } }

  /**
   * The containers All containers reads: the regular ones, the sidecars, and the init containers
   * that ran in one of [pods] at least. Debug containers are left out: each is one person's
   * session in one pod.
   */
  fun allRead(pods: List<KubePod>): List<String> {
    val ran = pods.flatMapTo(HashSet()) { p -> p.status.initContainerStatuses.filter(::hasLog).map { it.name } }
    return containers(pods).filter { it.role == ContainerRole.REGULAR || it.role == ContainerRole.SIDECAR || it.role == ContainerRole.INIT && it.name in ran }.map { it.name }
  }

  /**
   * How a log of [pods] opens: on the container [asked] for, else the one that needs a look
   * ([focus]), else the one the pods name ([named]), else on every container when there are
   * several ([allRead]), else on its one container.
   */
  fun opening(pods: List<KubePod>, asked: String?): LogOpening {
    (asked ?: focus(pods) ?: named(pods))?.let { return LogOpening(all = false, container = it) }
    if (allRead(pods).size > 1) return LogOpening(all = true, container = null)
    return LogOpening(all = false, container = pick(pods))
  }

  /**
   * The container a log of [pod] opens on, and its run: the one that needs a look ([focus]),
   * else with [preferPrevious] the one that restarted most, else none, and the log view decides
   * ([opening]). A container waiting to start again opens on the run that ended, which tells why;
   * with [preferPrevious], one that runs again after a crash does too.
   */
  fun target(pod: KubePod, preferPrevious: Boolean): LogTarget {
    val name = focus(listOf(pod)) ?: (if (preferPrevious) statuses(pod).filter { it.restartCount > 0 }.maxByOrNull { it.restartCount }?.name else null) ?: return LogTarget(null, previous = false)
    return LogTarget(name, previous(pod, name, preferPrevious))
  }

  /** The log of [container] of [pod]: the run that ended when it waits to start again, else the current one. */
  fun target(pod: KubePod, container: String): LogTarget = LogTarget(container, previous(pod, container, preferPrevious = false))

  /** How many pods a merged log reads and follows at most. */
  const val MAX_FOLLOWED = 20

  /**
   * How many streams a log follows at most, a stream being one container of one pod: each holds
   * a stream of the API server's connection and a thread. 20 pods of 2 containers follow 15.
   */
  const val MAX_STREAMS = 30

  /** The annotation that names the container `kubectl logs` reads when none is asked for. */
  const val DEFAULT_CONTAINER = "kubectl.kubernetes.io/default-container"

  /**
   * The pods of [pods] a merged log reads, at most [max]: the ones failing first, then those
   * that restarted or are not ready, then the healthy ones; the newest first within each.
   */
  fun followed(pods: List<KubePod>, max: Int = MAX_FOLLOWED): List<KubePod> =
    pods.map { rank(it) to it }.sortedWith(compareBy<Pair<Int, KubePod>> { it.first }.thenByDescending { it.second.metadata.creationTimestamp.orEmpty() }).take(max).map { it.second }

  private fun rank(pod: KubePod): Int =
    when {
      pod.problem != null || statuses(pod).any { failing(pod, it) } -> 0
      statuses(pod).any { it.restartCount > 0 } || pod.status.phase == "Pending" || pod.status.containerStatuses.any { !it.ready } -> 1
      else -> 2
    }

  /** Whether a container with [status] has a log to read: it runs, it ended, or it ran before. */
  fun hasLog(status: ContainerStatus?): Boolean = status != null && (status.state.running != null || status.state.terminated != null || ranBefore(status))

  private fun previous(pod: KubePod, container: String, preferPrevious: Boolean): Boolean {
    val status = statuses(pod).firstOrNull { it.name == container } ?: return false
    return ranBefore(status) && (preferPrevious || status.state.waiting != null)
  }

  /** Cannot start, or ended in failure; a container its pod's deletion stopped did not fail ([PodDeletion.stoppedBy]). */
  fun failing(pod: KubePod, status: ContainerStatus): Boolean = status.failing && !PodDeletion.stoppedBy(pod, status)

  /** Whether [status] is of a container that ran before its current run, which then has a previous run to read. */
  fun ranBefore(status: ContainerStatus): Boolean = status.restartCount > 0 || status.lastState.terminated != null

  /** The statuses of every container of [pod] that has a name: a pod read as a table line has statuses without one. */
  private fun statuses(pod: KubePod): List<ContainerStatus> = (pod.status.initContainerStatuses + pod.status.containerStatuses + pod.status.ephemeralContainerStatuses).filter { it.name.isNotEmpty() }
}
