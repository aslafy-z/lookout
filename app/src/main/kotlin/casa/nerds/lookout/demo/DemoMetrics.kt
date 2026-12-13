package casa.nerds.lookout.demo

import casa.nerds.lookout.kube.NodeUsageParse
import java.time.Instant
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl

/**
 * A VictoriaMetrics of the demo: a Service `monitoring/vmsingle-homelab` and the range queries
 * Lookout asks of it, answered with made-up series. Each series starts from what
 * metrics-server said of the machine or the pods at the capture and moves around it by the time
 * of day (UTC): a daily wave that stands at 1 at 16:30, so a chart ending then meets "Right now"
 * while the CPU of one ending 12 h away reads a quarter under it, some noise, a burst every day
 * at 14:05 to 14:20 (UTC) that is loud on `worker-1` and the `media` pods, and a short backup
 * bump at 02:14. The same time always gives the same value, so a zoom finds what the wide view
 * showed.
 */
class DemoMetrics(private val data: DemoData) {

  /** The Service that Lookout finds the store by ([casa.nerds.lookout.integrations.Discovery]). */
  fun service(): JsonObject =
    buildJsonObject {
      put("apiVersion", "v1")
      put("kind", "Service")
      putJsonObject("metadata") {
        put("name", NAME)
        put("namespace", NAMESPACE)
        put("uid", "0d3c5a52-5d3e-4a63-9a39-6f1a3c6b2e11")
        put("creationTimestamp", data.capturedAt.minusSeconds(30L * DAY).toString())
        putJsonObject("labels") { put("app.kubernetes.io/name", "vmsingle") }
      }
      putJsonObject("spec") {
        put("type", "ClusterIP")
        put("clusterIP", "10.96.40.29")
        putJsonArray("ports") {
          add(
            buildJsonObject {
              put("name", "http")
              put("port", PORT)
              put("protocol", "TCP")
              put("targetPort", PORT)
            }
          )
        }
        putJsonObject("selector") { put("app.kubernetes.io/name", "vmsingle") }
      }
    }

  /** Whether a proxied call to `namespace/name` at [path] is a query of this store. */
  fun answers(namespace: String, name: String, path: List<String>): Boolean = namespace == NAMESPACE && name.substringBefore(':') == NAME && path == QUERY_RANGE

  /** The matrix of one range query, as the Prometheus API writes it. */
  fun range(url: HttpUrl): String {
    val query = url.queryParameter("query").orEmpty()
    val start = url.queryParameter("start")?.toDoubleOrNull()?.toLong() ?: 0
    val end = url.queryParameter("end")?.toDoubleOrNull()?.toLong() ?: start
    val step = (url.queryParameter("step")?.toDoubleOrNull()?.toLong() ?: 60).coerceAtLeast(1)
    val times = generateSequence(start) { it + step }.takeWhile { it <= end }.toList()
    val series = series(query, step)
    return buildJsonObject {
        put("status", "success")
        putJsonObject("data") {
          put("resultType", "matrix")
          putJsonArray("result") {
            series.forEach { (labels, value) ->
              add(
                buildJsonObject {
                  putJsonObject("metric") { labels.forEach { (k, v) -> put(k, v) } }
                  put("values", buildJsonArray { times.forEach { t -> add(buildJsonArray { add(JsonPrimitive(t)); add(JsonPrimitive("%.6f".format(java.util.Locale.ROOT, value(t)))) }) } })
                }
              )
            }
          }
        }
      }
      .toString()
  }

  /** The series a query names, each a label set and its value at a time (epoch seconds). */
  private fun series(q: String, step: Long): List<Pair<Map<String, String>, (Long) -> Double>> {
    val namespace = NAMESPACE_IS.find(q)?.groupValues?.get(1)
    val pods = POD_IS.find(q)?.groupValues?.get(1)?.split("|")?.map { it.replace("\\\\.", ".").replace("\\.", ".") }.orEmpty()
    val node = NODE_IS.find(q)?.groupValues?.get(1)
    return when {
      "kube_pod_container_status_restarts_total" in q && q.startsWith("count(") -> listOf(one { _ -> 120.0 })
      "kube_pod_container_status_restarts_total" in q && namespace != null -> {
        // A pod in a crash loop restarts about every 5 minutes, its back-off's ceiling.
        val looping = pods.count { restarts(namespace, it) > LOOPING }
        listOf(one { _ -> looping * step / 300.0 })
      }
      "kubelet_volume_stats" in q && namespace != null -> {
        val used = "used_bytes" in q
        CLAIM_IS.find(q)?.groupValues?.get(1)?.split("|").orEmpty().map { it.replace("\\\\.", ".").replace("\\.", ".") }.map { claim ->
          val size = claimSize(namespace, claim)
          val fill = claimFill(namespace, claim)
          of(mapOf("persistentvolumeclaim" to claim)) { t -> if (used) size * (fill - 0.02 * (data.capturedAt.epochSecond - t).coerceAtLeast(0) / DAY.toDouble()).coerceIn(0.01, 1.0) else size }
        }
      }
      "id=\"/\"" in q -> {
        val cpu = "container_cpu_usage_seconds_total" in q
        val nodes = if ("sum by (node)" in q) nodeUsage().keys.toList() else listOfNotNull(node)
        nodes.mapNotNull { n ->
          val (cores, memory) = nodeUsage()[n] ?: return@mapNotNull null
          val loud = if (n == LOUD_NODE) 3.0 else 0.4
          val labels = if ("sum by (node)" in q) mapOf("node" to n) else emptyMap()
          if (cpu) of(labels) { t -> cores * cpuShape(n, t, loud) } else of(labels) { t -> memory * memoryShape(n, t, loud) }
        }
      }
      namespace != null && pods.isNotEmpty() -> {
        val loud = if (namespace == LOUD_NAMESPACE) 3.0 else 0.3
        val key = "$namespace/${pods.sorted().joinToString(",")}"
        val (cores, memory) = pods.map { podUsage(namespace, it) }.fold(0.0 to 0.0) { a, b -> (a.first + b.first) to (a.second + b.second) }
        when {
          "container_cpu_usage_seconds_total" in q -> listOf(one { t -> cores * cpuShape(key, t, loud) })
          "container_memory_working_set_bytes" in q -> listOf(one { t -> memory * memoryShape(key, t, loud) })
          "container_network_receive_bytes_total" in q -> listOf(one { t -> NETWORK * pods.size * cpuShape("$key|rx", t, loud) })
          "container_network_transmit_bytes_total" in q -> listOf(one { t -> NETWORK * 0.6 * pods.size * cpuShape("$key|tx", t, loud) })
          else -> emptyList()
        }
      }
      else -> emptyList()
    }
  }

  private fun of(labels: Map<String, String>, value: (Long) -> Double): Pair<Map<String, String>, (Long) -> Double> = labels to value

  private fun one(value: (Long) -> Double) = of(emptyMap(), value)

  /** CPU in cores and memory in bytes of each machine, as metrics-server read them at the capture. */
  private val nodes: Map<String, Pair<Double, Double>> by lazy {
    data.list("metrics.k8s.io/v1beta1/nodes").orEmpty().associate { n ->
      val usage = n["usage"] as? JsonObject
      name(n) to ((usage?.text("cpu")?.let(NodeUsageParse::cores) ?: 0.0) to (usage?.text("memory")?.let(NodeUsageParse::bytes) ?: 0.0))
    }
  }

  private fun nodeUsage() = nodes

  private val pods: Map<String, Pair<Double, Double>> by lazy {
    data.list("metrics.k8s.io/v1beta1/pods").orEmpty().associate { p ->
      val containers = (p["containers"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.get("usage") as? JsonObject }
      "${namespace(p)}/${name(p)}" to (containers.sumOf { it.text("cpu")?.let(NodeUsageParse::cores) ?: 0.0 } to containers.sumOf { it.text("memory")?.let(NodeUsageParse::bytes) ?: 0.0 })
    }
  }

  /** A pod metrics-server did not list (not running) uses a little, so its chart is not empty. */
  private fun podUsage(namespace: String, pod: String): Pair<Double, Double> = pods["$namespace/$pod"] ?: (0.002 to 24.0 * MIB)

  private fun restarts(namespace: String, pod: String): Int =
    data.list("v1/pods").orEmpty().firstOrNull { namespace(it) == namespace && name(it) == pod }?.let { p ->
      ((p["status"] as? JsonObject)?.get("containerStatuses") as? JsonArray).orEmpty().sumOf { ((it as? JsonObject)?.text("restartCount"))?.toIntOrNull() ?: 0 }
    } ?: 0

  private fun claimSize(namespace: String, claim: String): Double =
    data.list("v1/persistentvolumeclaims").orEmpty().firstOrNull { namespace(it) == namespace && name(it) == claim }?.let { c -> ((c["status"] as? JsonObject)?.get("capacity") as? JsonObject)?.text("storage")?.let(NodeUsageParse::bytes) } ?: (10.0 * GIB)

  /** How full the kubelets said the claim was at the capture, 0 to 1. */
  private fun claimFill(namespace: String, claim: String): Double {
    data.list("v1/nodes").orEmpty().forEach { n ->
      val summary = data.kubelet(name(n), "/stats/summary") as? JsonObject ?: return@forEach
      (summary["pods"] as? JsonArray).orEmpty().forEach { p ->
        ((p as? JsonObject)?.get("volume") as? JsonArray).orEmpty().forEach { v ->
          val vol = v as? JsonObject ?: return@forEach
          val ref = vol["pvcRef"] as? JsonObject ?: return@forEach
          if (ref.text("name") == claim && ref.text("namespace") == namespace) {
            val used = vol.text("usedBytes")?.toDoubleOrNull()
            val capacity = vol.text("capacityBytes")?.toDoubleOrNull()
            if (used != null && capacity != null && capacity > 0) return used / capacity
          }
        }
      }
    }
    return 0.4
  }

  companion object {
    const val NAMESPACE = "monitoring"
    const val NAME = "vmsingle-homelab"
    private const val PORT = 8429
    private val QUERY_RANGE = listOf("api", "v1", "query_range")
    private const val DAY = 86_400L
    private const val MIB = 1024.0 * 1024
    private const val GIB = MIB * 1024
    private const val NETWORK = 18_000.0
    private const val LOOPING = 5
    private const val LOUD_NODE = "worker-1"
    private const val LOUD_NAMESPACE = "media"

    private val NAMESPACE_IS = Regex("""namespace="([^"]+)"""")
    private val POD_IS = Regex("""pod=~"([^"]+)"""")
    private val NODE_IS = Regex("""\bnode="([^"]+)"""")
    private val CLAIM_IS = Regex("""persistentvolumeclaim=~"([^"]+)"""")

    /** A busy moment of the day, 0 outside it, rising to 1 and back over [from] to [to] (seconds of the day). */
    private fun bump(tod: Double, from: Double, to: Double): Double {
      if (tod < from || tod > to) return 0.0
      val x = (tod - from) / (to - from)
      return sin(PI * x).coerceAtLeast(0.0)
    }

    /** Noise in -1..1 that moves smoothly from one minute to the next, the same for [key] at any [t]. */
    private fun noise(key: String, t: Long): Double {
      fun at(minute: Long): Double {
        var h = key.hashCode().toLong() * 31 + minute
        h = h xor (h ushr 33)
        h *= -0x61c8864680b583ebL
        h = h xor (h ushr 29)
        return (abs(h % 2000) / 1000.0) - 1.0
      }
      val m = t / 60.0
      val a = floor(m).toLong()
      val f = m - a
      return at(a) * (1 - f) + at(a + 1) * f
    }

    private fun timeOfDay(t: Long): Double = ((t % DAY + DAY) % DAY).toDouble()

    /** The day's wave, at 1 at 16:30 UTC, about when the demo was captured. */
    private fun wave(t: Long, amplitude: Double): Double = 1 + amplitude * sin(2 * PI * (timeOfDay(t) - 16.5 * 3600) / DAY)

    private fun burst(t: Long): Double = bump(timeOfDay(t), 14 * 3600 + 5 * 60.0, 14 * 3600 + 20 * 60.0)

    private fun backup(t: Long): Double = bump(timeOfDay(t), 2 * 3600 + 14 * 60.0, 2 * 3600 + 22 * 60.0)

    private fun cpuShape(key: String, t: Long, loud: Double): Double = wave(t, 0.25) * (1 + 0.12 * noise(key, t)) * (1 + loud * burst(t) + 1.2 * backup(t))

    private fun memoryShape(key: String, t: Long, loud: Double): Double = wave(t, 0.04) * (1 + 0.015 * noise(key, t)) * (1 + 0.08 * loud * burst(t) + 0.1 * backup(t))

    private fun name(o: JsonObject): String = (o["metadata"] as? JsonObject)?.text("name").orEmpty()

    private fun namespace(o: JsonObject): String = (o["metadata"] as? JsonObject)?.text("namespace").orEmpty()

    private fun JsonObject.text(field: String): String? = (this[field] as? JsonPrimitive)?.contentOrNull
  }
}
