package casa.nerds.lookout.ui.logs

import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.PodLogs

/**
 * One container of one pod, which a log reads and follows on a stream of its own; [container]
 * null lets the kubelet pick the only one. [key] names it to [LiveTail]: neither a pod's nor a
 * container's name can hold a `/`.
 */
data class LogStream(val pod: String, val container: String?) {
  val key: String
    get() = "$pod/${container.orEmpty()}"

  companion object {
    fun of(key: String): LogStream = LogStream(key.substringBefore('/'), key.substringAfter('/', "").ifEmpty { null })
  }
}

/** What a log reads: its [pods], the [read] streams whose last lines it shows, and the [followed] ones it keeps open. */
data class StreamPlan(val pods: List<String>, val read: List<LogStream>, val followed: List<LogStream>)

/** The [pods] that join a followed log, each with its streams; [capped] when only the number of streams keeps the next one out. */
data class Joining(val pods: List<Pair<KubePod, List<LogStream>>>, val capped: Boolean)

object LogStreams {

  /**
   * The streams of [pod] for the containers read: with [all], each of [containers] the pod has,
   * an init container only once it ran; else the one of [containers], asked for, whatever the pod
   * says of it. A plain init container that ended well is read, not followed: it has no more to
   * write, and its stream would only end.
   */
  fun of(pod: KubePod, containers: List<String?>, all: Boolean): Pair<List<LogStream>, List<LogStream>> {
    val name = pod.metadata.name
    if (!all) return containers.map { LogStream(name, it) }.let { it to it }
    val spec = pod.spec
    val sidecars = spec.sidecars.toSet()
    val plainInit = spec.initContainers.map { it.name }.filterTo(HashSet()) { it !in sidecars }
    // A pod read as a table line tells no container: every one asked for is taken as its own.
    val has = (spec.containers.map { it.name } + spec.initContainers.map { it.name } + spec.ephemeralContainers.map { it.name }).toSet()
    val read = ArrayList<LogStream>()
    val followed = ArrayList<LogStream>()
    for (c in containers.filterNotNull()) {
      if (has.isNotEmpty() && c !in has) continue
      if (c in plainInit) {
        val status = pod.status.initContainerStatuses.firstOrNull { it.name == c }
        if (!PodLogs.hasLog(status)) continue
        read += LogStream(name, c)
        if (status?.state?.terminated?.exitCode != 0) followed += LogStream(name, c)
      } else {
        read += LogStream(name, c)
        followed += LogStream(name, c)
      }
    }
    return read to followed
  }

  /**
   * The init containers of [pod] among [containers] that started since the log opened: they run,
   * or ran, and their streams are not [known].
   */
  fun started(pod: KubePod, containers: List<String?>, known: Set<String>): List<LogStream> {
    val sidecars = pod.spec.sidecars.toSet()
    val plainInit = pod.spec.initContainers.map { it.name }.filterTo(HashSet()) { it !in sidecars }
    return of(pod, containers, all = true).first.filter { it.container in plainInit && it.key !in known }
  }

  /**
   * The pods of [order] a log reads and their streams: the pods in that order, those with none of
   * the containers read left out, while they are at most [maxPods] and their followed streams at
   * most [maxStreams]. The first pod is always read, its streams cut to [maxStreams].
   */
  fun plan(order: List<KubePod>, containers: List<String?>, all: Boolean, maxPods: Int = PodLogs.MAX_FOLLOWED, maxStreams: Int = PodLogs.MAX_STREAMS): StreamPlan {
    val pods = ArrayList<String>()
    val read = ArrayList<LogStream>()
    val followed = ArrayList<LogStream>()
    for (pod in order) {
      if (pods.size >= maxPods) break
      val (r, f) = of(pod, containers, all)
      // A pod with none of the containers read has nothing to show.
      if (r.isEmpty()) continue
      if (pods.isNotEmpty() && followed.size + f.size > maxStreams) break
      val kept = f.take(maxStreams - followed.size)
      pods += pod.metadata.name
      read += r.filter { it in kept || it !in f }
      followed += kept
    }
    return StreamPlan(pods, read, followed)
  }

  /**
   * The pods of [found] that take the slots left free by the ones followed, [busy], and their
   * [streams]: seen before or not, so that the new pods of a rollout come in as the old ones go.
   * Failing and newest first, as a log opens. A pod on its way out, or without the container
   * read, takes none.
   */
  fun joining(found: List<KubePod>, busy: Set<String>, streams: Int, containers: List<String?>, all: Boolean, maxPods: Int = PodLogs.MAX_FOLLOWED, maxStreams: Int = PodLogs.MAX_STREAMS): Joining {
    val free = found.filter { it.metadata.deletionTimestamp == null && it.metadata.name !in busy }
    val taken = ArrayList<Pair<KubePod, List<LogStream>>>()
    var open = streams
    for (pod in PodLogs.followed(free, max = free.size)) {
      if (busy.size + taken.size >= maxPods) break
      val has = PodLogs.containers(listOf(pod)).map { it.name }
      if (!all && has.isNotEmpty() && containers.none { it == null || it in has }) continue
      val own = of(pod, containers, all).second
      if (own.isEmpty()) continue
      if (open + own.size > maxStreams && (busy.isNotEmpty() || taken.isNotEmpty())) return Joining(taken, capped = true)
      taken += pod to own.take(maxStreams)
      open += own.size
    }
    return Joining(taken, capped = false)
  }

  /**
   * The pods a log is read again from: the ones read now that are not [deleted], then the others,
   * each part in the order of [order] (failing and newest first, a pod a person picked before them).
   */
  fun readOrder(pods: List<String>, deleted: Set<String>, order: List<String>): List<String> {
    val read = pods.toSet()
    return order.filter { it in read && it !in deleted } + order.filter { it !in read && it !in deleted }
  }
}
