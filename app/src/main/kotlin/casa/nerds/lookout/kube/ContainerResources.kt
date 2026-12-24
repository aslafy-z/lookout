package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong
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
    val suffix = suffixOf(s) ?: return null
    return s.removeSuffix(suffix.first).toDoubleOrNull()?.times(suffix.second)
  }

  private fun suffixOf(q: String): Pair<String, Double>? = SUFFIXES.firstOrNull { q.endsWith(it.first) }

  /**
   * The quantity [used] in the unit of [cap], to compare the two at a glance: "13824Mi" of "14Gi"
   * is "13.5Gi". It is rounded down, so a use under its cap never reads as at it, and stays as
   * written under a hundredth of that unit. So does a count, which a cap of "1k" would cut.
   */
  fun inUnitOf(cap: String, used: String): String {
    val unit = suffixOf(cap)
    val own = suffixOf(used)
    if (unit == own || (own == null && unit?.first == "k") || quantity(cap) == null) return used
    val hundredths = floor((quantity(used) ?: return used) / (unit?.second ?: 1.0) * 100 + EPS)
    return if (hundredths < 1) used else number(hundredths / 100, 2) + unit?.first.orEmpty()
  }

  /** The same for an [amount] of [resource] worked out from specs, which under a hundredth of that unit is in the one people write it in ([show]). */
  fun inUnitOf(cap: String, amount: Double, resource: String): String {
    val unit = suffixOf(cap)
    val hundredths = floor(amount / (unit?.second ?: 1.0) * 100 + EPS)
    return if (hundredths < 1) show(resource, amount) else number(hundredths / 100, 2) + unit?.first.orEmpty()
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
   * that is more, and the overhead of its runtime class. A pod has a limit only when every container has one. Pod-level resources win.
   */
  fun pod(podSpec: JsonElement?): PodAsk {
    val inits = podSpec.list("initContainers")
    val apps = podSpec.list("containers")
    val initAsks = inits.map { (it.at("restartPolicy").text() == "Always") to of(it) }
    val appAsks = apps.map(::of)
    val podRequests = amounts(podSpec.at("resources", "requests"))
    val podLimits = amounts(podSpec.at("resources", "limits"))
    val overhead = amounts(podSpec.at("overhead"))
    val keys = ordered(initAsks.flatMap { it.second.keys } + appAsks.flatMap { it.keys } + podRequests.keys + podLimits.keys + overhead.keys)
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
        // The overhead raises a limit, and makes none.
        val more = overhead[k] ?: 0.0
        Ask(request?.plus(more) ?: overhead[k], limit?.plus(more))
      }
    // Said only when an init step is what the pod's request comes to, for one resource at least.
    val initCounted = podRequests.isEmpty() && keys.any { k -> phases { it[k]?.request }.let { (running, init) -> init > running } }
    return PodAsk(asks, initCounted)
  }

  /** Each container of [podSpec] with what it asks for, the init containers first. */
  fun containers(podSpec: JsonElement?): List<Pair<String, Map<String, Ask>>> = (podSpec.list("initContainers") + podSpec.list("containers")).map { it.at("name").text().orEmpty() to of(it) }

  /** The name of [resource] within a line. */
  fun name(resource: String): Txt =
    when (resource) {
      CPU -> txt(R.string.res_cpu)
      MEMORY -> txt(R.string.res_memory)
      EPHEMERAL -> txt(R.string.res_ephemeral)
      else -> raw(resource)
    }

  /** What [ask] asks for and may use of [resource]: "100m–500m", "128Mi, no limit", one value when both are the same. */
  fun value(resource: String, ask: Ask): Txt {
    val request = ask.request?.let { show(resource, it) }
    val limit = ask.limit?.let { show(resource, it) }
    return when {
      request == null && limit == null -> txt(R.string.res_value_unset)
      limit == null -> txt(R.string.res_value_no_limit, request!!)
      request == null || request == limit -> raw(limit)
      else -> raw("$request–$limit")
    }
  }

  /** A use of [resource], which is no round number as a request is: whole millicores under a core, a decimal at most from there. */
  fun showUse(resource: String, value: Double): String =
    when (resource) {
      CPU -> if (value < 1) (if (value > 0 && value < 0.001) "<1m" else "${(value * 1000).roundToLong()}m") else number(value, 1)
      MEMORY, SWAP, DISK, IMAGE_DISK -> USE_UNITS.firstOrNull { value >= it.second }?.let { (unit, size) -> (value / size).let { x -> if (x >= 100) "${x.roundToLong()}" else number(x, 1) } + unit } ?: "${value.roundToLong()}"
      else -> show(resource, value)
    }

  private fun cpu(cores: Double): String {
    if (cores == 0.0) return "0"
    val tenths = cores * 10
    if (cores >= 1 && abs(tenths - Math.round(tenths)) < EPS) return number(cores, 1)
    return number(cores * 1000, 3) + "m"
  }

  /** [n] in the unit it is a round number of, as a request is written, else rounded: the memory and the disk a machine measures are round in Ki alone ("65780432Ki"). */
  private fun bytes(n: Double): String {
    if (n == 0.0) return "0"
    BYTE_UNITS.firstOrNull { (_, size) ->
      val x = n / size
      x >= 1 && x < READABLE && abs(x * 100 - Math.round(x * 100)) < EPS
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

  /** [keys] as they are listed: CPU, memory, ephemeral storage, then the others by name. */
  fun ordered(keys: Collection<String>): List<String> {
    val set = keys.toSet()
    return listOf(CPU, MEMORY, EPHEMERAL).filter { it in set } + (set - setOf(CPU, MEMORY, EPHEMERAL)).sorted()
  }

  private fun amounts(e: JsonElement?): Map<String, Double> =
    (e as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let(::quantity)?.let { k to it } }.toMap()

  const val CPU = "cpu"
  const val MEMORY = "memory"
  const val EPHEMERAL = "ephemeral-storage"
  const val SWAP = "swap"
  const val DISK = "disk"
  const val IMAGE_DISK = "image-disk"
  private val BYTES = setOf(MEMORY, EPHEMERAL, SWAP, DISK, IMAGE_DISK, "storage")

  /** The resources a container without a limit may use without bound; any other it gets only by naming it. */
  private val UNBOUNDED_WITHOUT_LIMIT = setOf(CPU, MEMORY, EPHEMERAL)
  private const val EPS = 1e-6

  /** A number from here on is too long to compare at a glance. */
  private const val READABLE = 100_000

  private const val KI = 1024.0
  private val SUFFIXES =
    listOf(
      "Ki" to KI, "Mi" to KI * KI, "Gi" to KI * KI * KI, "Ti" to KI * KI * KI * KI, "Pi" to KI * KI * KI * KI * KI, "Ei" to KI * KI * KI * KI * KI * KI,
      "n" to 1e-9, "u" to 1e-6, "m" to 1e-3, "k" to 1e3, "M" to 1e6, "G" to 1e9, "T" to 1e12, "P" to 1e15, "E" to 1e18,
    )

  /** The units of a use, largest first: binary, as specs are mostly written. */
  private val USE_UNITS = listOf("Ti" to KI * KI * KI * KI, "Gi" to KI * KI * KI, "Mi" to KI * KI, "Ki" to KI)

  /** Largest first, a binary unit before the decimal one of its size. */
  private val BYTE_UNITS =
    listOf("Ei" to KI * KI * KI * KI * KI * KI, "E" to 1e18, "Pi" to KI * KI * KI * KI * KI, "P" to 1e15, "Ti" to KI * KI * KI * KI, "T" to 1e12, "Gi" to KI * KI * KI, "G" to 1e9, "Mi" to KI * KI, "M" to 1e6, "Ki" to KI, "k" to 1e3)
}
