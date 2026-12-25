package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Series
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** What the pods of a page ask for: [each] of them as the scheduler counts it, and each of its [containers] by name. */
data class PodAsks(val each: PodAsk, val containers: List<Pair<String, Map<String, Ask>>>)

/** CPU in cores and memory in bytes that containers use now, by pod and then by container. */
data class PodsUse(val byPod: Map<String, Map<String, NodeUsage>>) {

  /** What [pod] uses in all; null when nothing was read of it. */
  fun pod(pod: String): NodeUsage? = byPod[pod]?.values?.let(::sum)

  fun container(pod: String, container: String): NodeUsage? = byPod[pod]?.get(container)

  /** What [pods] use together; null when nothing was read of any. */
  fun all(pods: List<String>): NodeUsage? = pods.mapNotNull(::pod).takeIf { it.isNotEmpty() }?.let(::sum)

  private fun sum(of: Collection<NodeUsage>) = NodeUsage(Top.sum(of.map { it.cpuCores }), Top.sum(of.map { it.memoryBytes }))

  companion object {
    fun of(items: List<PodMetrics>): PodsUse =
      PodsUse(items.associate { p -> p.metadata.name to p.containers.associate { c -> c.name to NodeUsage(c.usage["cpu"]?.let(NodeUsageParse::cores), c.usage["memory"]?.let(NodeUsageParse::bytes)) } })

    /** The last point of each series, which names its `pod` and its `container`. */
    fun of(cpu: List<Series>, memory: List<Series>): PodsUse {
      fun last(series: List<Series>) =
        series.mapNotNull { s -> s.points.lastOrNull { !it.value.isNaN() }?.let { p -> s.labels["pod"]?.let { pod -> s.labels["container"]?.let { c -> (pod to c) to p.value } } } }.toMap()
      val cores = last(cpu)
      val bytes = last(memory)
      return PodsUse((cores.keys + bytes.keys).groupBy { it.first }.mapValues { (_, keys) -> keys.associate { it.second to NodeUsage(cores[it], bytes[it]) } })
    }
  }
}

/**
 * One resource as a page tells it: what is [used] now, null when it is not known, against the
 * [request] and the [limit], null where there is none. [each] is what one pod asks for, told
 * when the line adds up several. [unbounded] of [containers] have no limit. [measured] of [pods]
 * are in what is used, told when some are not. [look] marks one that cannot all be given.
 * [warnFrom] is the share of the limit from which it is short, where it has a mark of its own.
 * [given] says what of it the namespace set ([NamespaceDefaults]).
 */
data class ResourceLine(
  val resource: String,
  val used: Double?,
  val request: Double?,
  val limit: Double?,
  val each: Ask? = null,
  val unbounded: Int = 0,
  val containers: Int = 0,
  val measured: Int = 0,
  val pods: Int = 0,
  val look: Boolean = false,
  val warnFrom: Double? = null,
  val given: Txt? = null,
) {
  /** Where the bar ends: the limit, or without one the request, or the use once it is past it. */
  private val end: Double?
    get() = if (used == null) null else (limit ?: request?.let { maxOf(it, used) })?.takeIf { it > 0 }

  /** How full the bar is; null without a bar. */
  val fill: Float?
    get() = end?.let { (used!! / it).toFloat().coerceIn(0f, 1f) }

  /** Where the request stands on the bar; null when it is its end. */
  val mark: Float?
    get() = end?.let { e -> request?.takeIf { it > 0 && it < e }?.let { (it / e).toFloat() } }

  /** The share of the limit in use; null without a limit. */
  val ofLimit: Double?
    get() = if (used != null && limit != null && limit > 0) used / limit else null

  /** Whether it runs out as it fills up: a counted resource (a GPU) is there to be held. */
  val runsOut: Boolean
    get() = ofLimit != null && resource in RUN_OUT

  /** The use against the limit in the fewest words: "420m / 2", "420m, asks 1"; what is asked for when the use is not known. */
  val short: Txt
    get() =
      when {
        used == null -> ContainerResources.value(resource, Ask(request, limit))
        limit != null -> raw("${ContainerResources.showUse(resource, used)} / ${ContainerResources.show(resource, limit)}")
        request != null -> txt(R.string.res_use_asks, ContainerResources.showUse(resource, used), ContainerResources.show(resource, request))
        else -> raw(ContainerResources.showUse(resource, used))
      }

  /** What is used now, or without it what is asked for. */
  val value: Txt
    get() = if (used != null) raw(ContainerResources.showUse(resource, used)) else short

  /** What the bar shows, in words; null when [value] says it all. [tight] is the share of the limit from which it is told. */
  fun words(tight: Double): Txt? {
    val asked =
      when {
        used == null -> null
        request == null -> txt(R.string.metrics_no_request)
        else -> txt(if (used <= request) R.string.res_of_asked else R.string.res_over_asked, ContainerResources.show(resource, request))
      }
    val share = ofLimit
    val most =
      when {
        share != null && share >= tight -> txt(R.string.res_limit_share, (share * 100).toInt(), ContainerResources.show(resource, limit!!))
        used != null && limit != null -> txt(R.string.metrics_limit, ContainerResources.show(resource, limit))
        limit == null && unbounded in 1..<containers -> txt(R.string.metrics_no_limit_some, unbounded, containers)
        used != null -> txt(R.string.metrics_no_limit)
        else -> null
      }
    val part = if (used != null && measured in 1..<pods) txt(R.string.res_measured, measured, pods) else null
    return listOfNotNull(asked, most, part, each?.let { txt(R.string.res_each_pod, ContainerResources.value(resource, it)) }, given).takeIf { it.isNotEmpty() }?.joined(" \u00b7 ")
  }
}

private val RUN_OUT = setOf(ContainerResources.CPU, ContainerResources.MEMORY, NodeResources.PODS, NodeResources.SWAP, NodeResources.DISK, NodeResources.IMAGE_DISK)

/** A pod of a workload with what it uses, for the split of a total. */
data class PodShare(val pod: String, val lines: List<ResourceLine>) {
  /** The line closest to its limit. */
  val fullest: ResourceLine?
    get() = lines.filter { it.ofLimit != null }.maxByOrNull { it.ofLimit!! }
}

/** A [container] killed for memory that runs again and is not ready, [used] of memory being all of its [limit]. [alone] is whether its pod has no other. */
data class MemoryFull(val container: String, val used: Double, val limit: Double, val alone: Boolean) {
  val said: Txt
    get() = txt(R.string.pod_memory_full, ContainerResources.showUse(ContainerResources.MEMORY, used), ContainerResources.show(ContainerResources.MEMORY, limit)).let { if (alone) it else raw("$container: ") + it }
}

/** The Resources section of a page: what its pods use, ask for and may use, added up and split. */
object ResourceUse {

  /** From this share of its limit on, a container's memory is full: the kernel takes back what it can before it kills. */
  private const val FULL = 0.95

  /**
   * The first container of the [pods] that are not ready whose memory is full, by its [use], and that was killed for it
   * before: the files it reads count in what it uses, which fills the memory of a healthy database that starts.
   */
  fun full(pods: List<KubePod>, use: PodsUse): MemoryFull? =
    pods.filter { it.notReadySince != null }.firstNotNullOfOrNull { pod ->
      pod.status.containerStatuses.filter { !it.ready && it.state.running != null && it.lastState.terminated?.reason == PodFailure.KILLED_FOR_MEMORY }.firstNotNullOfOrNull { status ->
        val limit = pod.spec.containers.firstOrNull { it.name == status.name }?.resources?.limits?.get(ContainerResources.MEMORY)?.let(ContainerResources::quantity)
        val used = use.container(pod.metadata.name, status.name)?.memoryBytes
        if (limit == null || used == null || used < limit * FULL) null else MemoryFull(status.name, used, limit, alone = pod.spec.containers.size == 1)
      }
    }

  /** What the pods made from [obj] of [kind] ask for; null for a kind that makes none. */
  fun asks(obj: JsonObject, kind: String): PodAsks? = TemplateRefs.podSpec(obj, kind)?.let { PodAsks(ContainerResources.pod(it), ContainerResources.containers(it)) }

  /**
   * [asks] as the [running] pods have it, once they all ask for the same: a LimitRange or an
   * autoscaler sets on a pod what the template it is made from does not say.
   */
  fun asMade(asks: PodAsks, running: List<KubePod>): PodAsks {
    val specs = running.map { PodSpec(containers = bare(it.spec.containers), initContainers = bare(it.spec.initContainers), resources = it.spec.resources, overhead = it.spec.overhead) }
    val spec = specs.distinct().singleOrNull()?.takeIf { it.containers.isNotEmpty() }?.let { KubeClient.json.encodeToJsonElement(PodSpec.serializer(), it) } ?: return asks
    return PodAsks(ContainerResources.pod(spec), ContainerResources.containers(spec))
  }

  private fun bare(containers: List<ContainerSpec>) = containers.map { ContainerSpec(name = it.name, resources = it.resources, restartPolicy = it.restartPolicy) }

  /** The pods of [pods] that hold what they ask for: one that ended holds nothing. */
  fun running(pods: List<KubePod>): List<KubePod> = pods.filter { it.status.phase != "Succeeded" && it.status.phase != "Failed" }

  /**
   * A line per resource for [pods] that run together, or for one pod as [asks] describes it when
   * none does. CPU and memory are always there once one of the resources is set or used; empty
   * when nothing is.
   */
  fun lines(asks: PodAsks, pods: List<KubePod>, use: PodsUse?): List<ResourceLine> {
    val total = asks.each.times(pods.size.coerceAtLeast(1)).asks
    val used = use?.all(pods.map { it.metadata.name })
    val cpu = PodResources.cpu(pods).takeIf { pods.isNotEmpty() }
    val memory = PodResources.memory(pods).takeIf { pods.isNotEmpty() }
    val measured = pods.mapNotNull { use?.pod(it.metadata.name) }
    val lines =
      ContainerResources.ordered(total.keys + listOf(ContainerResources.CPU, ContainerResources.MEMORY)).map { k ->
        val each = asks.each.asks[k]?.takeIf { pods.size > 1 && (it.request != null || it.limit != null) }
        val levels = if (k == ContainerResources.CPU) cpu else if (k == ContainerResources.MEMORY) memory else null
        val now = if (k == ContainerResources.CPU) used?.cpuCores else if (k == ContainerResources.MEMORY) used?.memoryBytes else null
        if (levels != null) {
          val isCpu = k == ContainerResources.CPU
          val kept = if (isCpu) PodResources.cpuKept(pods) else PodResources.memoryKept(pods)
          ResourceLine(k, now, kept, levels.limit, each, levels.unbounded, levels.containers, measured.count { (if (isCpu) it.cpuCores else it.memoryBytes) != null }, pods.size, given = NamespaceDefaults.words(k, pods))
        } else ResourceLine(k, now, total[k]?.request, total[k]?.limit, each, given = NamespaceDefaults.words(k, pods))
      }
    return if (lines.all { it.used == null && it.request == null && it.limit == null }) emptyList() else lines
  }

  /** Each container of [asks] with what it uses in [pod], when the page is of one pod and the use is known. */
  fun containers(asks: PodAsks, pod: String?, use: PodsUse?): List<Pair<String, List<ResourceLine>>> =
    asks.containers.map { (name, of) -> name to split(of, pod?.let { use?.container(it, name) }) }

  /** Each of [pods] with what it uses, the closest to a limit first; empty when the use of none is known. */
  fun pods(pods: List<KubePod>, use: PodsUse?): List<PodShare> =
    pods
      .mapNotNull { pod -> use?.pod(pod.metadata.name)?.let { now -> PodShare(pod.metadata.name, listOf(level(ContainerResources.CPU, now.cpuCores, PodResources.cpu(listOf(pod))), level(ContainerResources.MEMORY, now.memoryBytes, PodResources.memory(listOf(pod))))) } }
      .sortedByDescending { it.fullest?.ofLimit ?: -1.0 }

  private fun level(resource: String, used: Double?, of: ResourceLevels) = ResourceLine(resource, used, of.request, of.limit, unbounded = of.unbounded, containers = of.containers)

  private fun split(of: Map<String, Ask>, now: NodeUsage?): List<ResourceLine> =
    ContainerResources.ordered(of.keys + listOf(ContainerResources.CPU, ContainerResources.MEMORY)).map { k ->
      ResourceLine(k, if (k == ContainerResources.CPU) now?.cpuCores else if (k == ContainerResources.MEMORY) now?.memoryBytes else null, of[k]?.request, of[k]?.limit)
    }

  /** [lines] on one line: "CPU 420m / 2 \u00b7 memory 3.5Gi / 4Gi"; "No requests or limits" when there is nothing to tell. */
  fun line(lines: List<ResourceLine>): Txt =
    if (lines.all { it.used == null && it.request == null && it.limit == null }) txt(R.string.res_none)
    else lines.map { txt(R.string.res_one, ContainerResources.name(it.resource), it.short) }.joined(" \u00b7 ")
}
