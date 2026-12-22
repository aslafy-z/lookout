package casa.nerds.lookout.kube

import androidx.annotation.PluralsRes
import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What a container or a pod asks for of one resource ([request]) and may use of it ([limit]), in
 * cores, bytes or a count. A null [limit] is no limit; a null [request] is none asked for.
 */
data class Ask(val request: Double?, val limit: Double?)

/**
 * What a pod asks for, by resource, as the scheduler counts it. [initCounted] says init
 * containers set part of it by the largest of them, not by a sum of every container.
 */
data class PodAsk(val asks: Map<String, Ask>, val initCounted: Boolean) {
  /** [n] such pods together. */
  fun times(n: Int): PodAsk = copy(asks = asks.mapValues { (_, a) -> Ask(a.request?.times(n), a.limit?.times(n)) })
}

/** Requests and limits read from pod specs and put in a few words, for container rows and the totals of a workload. */
object ContainerResources {

  /** A Kubernetes quantity as a number: decimal (`m`, `k`, `M`, `G`) and binary (`Ki`, `Mi`, `Gi`) suffixes, an exponent, or plain. */
  fun quantity(q: String): Double? {
    val s = q.trim()
    if (s.isEmpty()) return null
    if (!s.last().isLetter()) return s.toDoubleOrNull()
    val suffix = SUFFIXES.firstOrNull { s.endsWith(it.first) } ?: return null
    return s.removeSuffix(suffix.first).toDoubleOrNull()?.times(suffix.second)
  }

  /** [value] of [resource] in the unit people write it in: millicores or cores, bytes in the unit they read cleanly in, a count. */
  fun show(resource: String, value: Double): String =
    when {
      resource == "cpu" -> cpu(value)
      resource in BYTES || resource.startsWith("hugepages-") -> bytes(value)
      else -> number(value, 3)
    }

  /**
   * What [container] asks for of each resource it names: CPU and memory first, then ephemeral
   * storage and the others by name. A limit alone is the request too, as Kubernetes defaults it.
   */
  fun of(container: JsonElement?): Map<String, Ask> {
    val requests = amounts(container.at("resources", "requests"))
    val limits = amounts(container.at("resources", "limits"))
    return ordered(requests.keys + limits.keys).associateWith { k -> Ask(requests[k] ?: limits[k], limits[k]) }
  }

  /**
   * What a pod of [podSpec] asks for, as the scheduler and the kubelet count it: its app containers
   * and sidecars added up, or its largest init container with the sidecars started before it, when
   * that is more. A pod has a limit only when every container has one. Pod-level resources win.
   */
  fun pod(podSpec: JsonElement?): PodAsk {
    val inits = podSpec.list("initContainers")
    val apps = podSpec.list("containers")
    val initAsks = inits.map { (it.at("restartPolicy").text() == "Always") to of(it) }
    val appAsks = apps.map(::of)
    val podRequests = amounts(podSpec.at("resources", "requests"))
    val podLimits = amounts(podSpec.at("resources", "limits"))
    val keys = ordered(initAsks.flatMap { it.second.keys } + appAsks.flatMap { it.keys } + podRequests.keys + podLimits.keys)
    // The Kubernetes rule (PodRequests in k8s.io/component-helpers): sidecars add to the app containers, and an
    // init container runs beside the sidecars started before it.
    // The two phases of a pod: its app containers with the sidecars running, and its largest init step.
    fun phases(value: (Map<String, Ask>) -> Double?): Pair<Double, Double> {
      var running = appAsks.sumOf { value(it) ?: 0.0 }
      var sidecars = 0.0
      var initMax = 0.0
      for ((sidecar, asks) in initAsks) {
        val v = value(asks) ?: 0.0
        if (sidecar) {
          running += v
          sidecars += v
          initMax = maxOf(initMax, sidecars)
        } else {
          initMax = maxOf(initMax, v + sidecars)
        }
      }
      return running to initMax
    }
    fun effective(value: (Map<String, Ask>) -> Double?): Double = phases(value).let { (running, init) -> maxOf(running, init) }
    val every = initAsks.map { it.second } + appAsks
    val asks =
      keys.associateWith { k ->
        // A pod-level limit alone is the request too only where no container asks for any, as Kubernetes defaults it.
        val request = podRequests[k] ?: if (every.any { it[k]?.request != null }) effective { it[k]?.request } else podLimits[k]
        // A container without a CPU, memory or ephemeral-storage limit is unbounded; one that does not
        // name an extended resource or hugepages gets none of it, so only those who name it count.
        val bounded = k !in UNBOUNDED_WITHOUT_LIMIT
        val limit = podLimits[k] ?: if (every.isNotEmpty() && every.all { it[k]?.limit != null || (bounded && it[k] == null) }) effective { it[k]?.limit } else null
        Ask(request, limit)
      }
    // Said only when an init step is what the pod's request comes to, for one resource at least.
    val initCounted = podRequests.isEmpty() && keys.any { k -> phases { it[k]?.request }.let { (running, init) -> init > running } }
    return PodAsk(asks, initCounted)
  }

  /**
   * [asks] on one line: "CPU 100m–500m · memory 128Mi, no limit", a value alone when request and
   * limit are the same. CPU and memory are always told; the others when set. Nothing set at all
   * is one quiet line.
   */
  fun line(asks: Map<String, Ask>): Txt {
    if (asks.values.none { it.request != null || it.limit != null }) return txt(R.string.res_none)
    val shown = ordered(asks.keys + listOf(CPU, MEMORY)).filter { it == CPU || it == MEMORY || asks[it]?.let { a -> a.request != null || a.limit != null } == true }
    return shown.map { k ->
      val name = when (k) {
        CPU -> txt(R.string.res_cpu)
        MEMORY -> txt(R.string.res_memory)
        EPHEMERAL -> txt(R.string.res_ephemeral)
        else -> raw(k)
      }
      val a = asks[k]
      val request = a?.request?.let { show(k, it) }
      val limit = a?.limit?.let { show(k, it) }
      when {
        request == null && limit == null -> txt(R.string.res_not_set, name)
        limit == null -> txt(R.string.res_no_limit, name, request!!)
        request == null || request == limit -> txt(R.string.res_one, name, limit)
        else -> txt(R.string.res_range, name, request, limit)
      }
    }.joined(" · ")
  }

  /**
   * The rows of a workload's page for what its pods ask for: per pod, then for [pods] of them
   * ([many] names how they run together), then a note when init containers count by the largest.
   */
  fun rows(podSpec: JsonElement?, pods: Int, @PluralsRes many: Int = R.plurals.res_all_pods): List<Pair<Txt, Txt>> {
    if (podSpec == null) return emptyList()
    val pod = pod(podSpec)
    val set = pod.asks.values.any { it.request != null || it.limit != null }
    return listOfNotNull(
      txt(R.string.label_res_per_pod) to line(pod.asks),
      if (set && pods > 1) plural(many, pods, pods) to line(pod.times(pods).asks) else null,
      if (pod.initCounted) txt(R.string.label_res_init) to txt(R.string.res_init_counted) else null,
    )
  }

  private fun cpu(cores: Double): String {
    if (cores == 0.0) return "0"
    val tenths = cores * 10
    if (cores >= 1 && abs(tenths - Math.round(tenths)) < EPS) return number(cores, 1)
    return number(cores * 1000, 3) + "m"
  }

  private fun bytes(n: Double): String {
    if (n == 0.0) return "0"
    BYTE_UNITS.firstOrNull { (_, size) ->
      val x = n / size
      x >= 1 && abs(x * 100 - Math.round(x * 100)) < EPS
    }?.let { (unit, size) -> return number(n / size, 2) + unit }
    BYTE_UNITS.firstOrNull { (unit, size) -> unit.endsWith("i") && n / size >= 1 }?.let { (unit, size) ->
      val x = n / size
      return (if (x >= 100) "${x.roundToLong()}" else number(Math.round(x * 10) / 10.0, 1)) + unit
    }
    // Less than a byte is a quantity written wrong (`100m` of memory): "<1" says so, where "0" would hide it.
    return if (n < 1) "<1" else "${n.roundToLong()}"
  }

  /** [x] with at most [decimals] decimals, trailing zeros dropped, written the same in every locale. */
  private fun number(x: Double, decimals: Int): String =
    "%.${decimals}f".format(Locale.ROOT, x).let { if ('.' in it) it.trimEnd('0').trimEnd('.') else it }

  private fun ordered(keys: Collection<String>): List<String> {
    val set = keys.toSet()
    return listOf(CPU, MEMORY, EPHEMERAL).filter { it in set } + (set - setOf(CPU, MEMORY, EPHEMERAL)).sorted()
  }

  private fun amounts(e: JsonElement?): Map<String, Double> =
    (e as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let(::quantity)?.let { k to it } }.toMap()

  private fun JsonElement?.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this ?: return null
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement?.list(key: String): List<JsonElement> = (this.at(key) as? JsonArray).orEmpty()

  private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull

  private const val CPU = "cpu"
  private const val MEMORY = "memory"
  private const val EPHEMERAL = "ephemeral-storage"
  private val BYTES = setOf(MEMORY, EPHEMERAL, "storage")

  /** The resources a container without a limit may use without bound; any other it gets only by naming it. */
  private val UNBOUNDED_WITHOUT_LIMIT = setOf(CPU, MEMORY, EPHEMERAL)
  private const val EPS = 1e-6

  private const val KI = 1024.0
  private val SUFFIXES =
    listOf(
      "Ki" to KI, "Mi" to KI * KI, "Gi" to KI * KI * KI, "Ti" to KI * KI * KI * KI, "Pi" to KI * KI * KI * KI * KI, "Ei" to KI * KI * KI * KI * KI * KI,
      "n" to 1e-9, "u" to 1e-6, "m" to 1e-3, "k" to 1e3, "M" to 1e6, "G" to 1e9, "T" to 1e12, "P" to 1e15, "E" to 1e18,
    )

  /** Largest first, a binary unit before the decimal one of its size. */
  private val BYTE_UNITS =
    listOf("Ei" to KI * KI * KI * KI * KI * KI, "E" to 1e18, "Pi" to KI * KI * KI * KI * KI, "P" to 1e15, "Ti" to KI * KI * KI * KI, "T" to 1e12, "Gi" to KI * KI * KI, "G" to 1e9, "Mi" to KI * KI, "M" to 1e6, "Ki" to KI, "k" to 1e3)
}
