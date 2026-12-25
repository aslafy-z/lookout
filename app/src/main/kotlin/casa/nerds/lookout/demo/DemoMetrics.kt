package casa.nerds.lookout.demo

import casa.nerds.lookout.integrations.EndedAlerts
import casa.nerds.lookout.integrations.Prom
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
 * of day (UTC): a daily wave that stands at 1 at 16:30, so a chart ending then meets the Overview
 * while the CPU of one ending 12 h away reads a quarter under it, some noise, a burst every day
 * at 14:05 to 14:20 (UTC) that is loud on `worker-1` and the `media` pods, and a short backup
 * bump at 02:14. The same time always gives the same value, so a zoom finds what the wide view
 * showed. Its node-exporter series give `worker-2` some memory pressure all day and fill
 * `worker-3`'s `/var` to 88 %, so the Machines rows have something to warn of.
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
    val pods = POD_IS.find(q)?.groupValues?.get(1)?.split("|")?.map { it.replace("\\\\.", ".").replace("\\.", ".") }.orEmpty().flatMap { if (namespace != null && '[' in it) madeBy(namespace, Regex(it)) else listOf(it) }
    val lone = CONTAINER_IS.find(q)?.groupValues?.get(1)
    val node = NODE_IS.find(q)?.groupValues?.get(1)
    val machine = NODENAME_IS.find(q)?.groupValues?.get(1)
    val exporter = machine?.let { nodeUsage()[it] }
    return when {
      "ALERTS{" in q -> ended()
      // node-exporter, for every machine at once (the Machines row) or one machine (its Metrics tab).
      "label_replace" in q && "node_pressure_memory" in q -> nodeUsage().keys.map { n -> of(mapOf("node" to n)) { t -> memoryPressure(n, t) } }
      "label_replace" in q && "node_filesystem_avail_bytes" in q -> nodeUsage().keys.map { n -> of(mapOf("node" to n)) { t -> fill(n, "/var", t) } }
      machine != null && "node_pressure_memory" in q -> listOf(one { t -> memoryPressure(machine, t) })
      machine != null && "node_pressure_io" in q -> listOf(one { t -> 0.6 + 0.2 * noise("$machine|io", t) + 14 * backup(t) })
      exporter != null && "mode=\"iowait\"" in q -> listOf(one { t -> exporter.first * 0.06 * cpuShape("$machine|iowait", t, 0.3) * (1 + 5 * backup(t)) })
      exporter != null && "node_load1" in q -> listOf(one { t -> exporter.first * 1.4 * cpuShape("$machine|load", t, loudness(machine)) })
      exporter != null && "node_memory_Cached_bytes" in q -> listOf(one { t -> exporter.second * 1.8 * memoryShape("$machine|cache", t, 0.2) })
      machine != null && "node_disk_read_bytes_total" in q -> listOf(one { t -> 120_000.0 * cpuShape("$machine|read", t, loudness(machine)) })
      machine != null && "node_disk_written_bytes_total" in q -> listOf(one { t -> 450_000.0 * cpuShape("$machine|write", t, 0.3) * (1 + 6 * backup(t)) })
      machine != null && "node_network_receive_bytes_total" in q -> listOf(one { t -> 220_000.0 * cpuShape("$machine|nrx", t, loudness(machine)) })
      machine != null && "node_network_transmit_bytes_total" in q -> listOf(one { t -> 140_000.0 * cpuShape("$machine|ntx", t, loudness(machine)) })
      machine != null && "node_filesystem_avail_bytes" in q -> MOUNTS.map { m -> of(mapOf("mountpoint" to m)) { t -> fill(machine, m, t) } }
      exporter != null && "node_hwmon_temp_celsius" in q -> listOf(one { t -> 41 + 9 * (cpuShape("$machine|temp", t, loudness(machine)) - 1).coerceAtLeast(-0.5) })
      "kube_pod_info" in q && node != null -> data.list("v1/pods").orEmpty().count { ((it["spec"] as? JsonObject)?.text("nodeName")) == node }.toDouble().let { pods -> listOf(one { _ -> pods }) }
      "kube_pod_container_status_restarts_total" in q && q.startsWith("count(") -> listOf(one { _ -> 120.0 })
      "kube_pod_container_status_restarts_total" in q && namespace != null -> {
        // A pod in a crash loop restarts about every 5 minutes, its back-off's ceiling.
        val looping = pods.count { restarts(namespace, it) > LOOPING }
        listOf(one { _ -> looping * step / 300.0 })
      }
      // The rule of the alert on a claim filling up, for every claim or, narrowed to the labels of one, for that one.
      "kubelet_volume_stats_available_bytes" in q -> claims().filter { (ns, claim) -> "label_replace" !in q || "\"$ns\"" in q && "\"$claim\"" in q }.map { (ns, claim) ->
        of(mapOf("namespace" to ns, "persistentvolumeclaim" to claim)) { t -> 1 - used(ns, claim, t) }
      }
      "kubelet_volume_stats" in q && namespace != null -> {
        val used = "used_bytes" in q
        CLAIM_IS.find(q)?.groupValues?.get(1)?.split("|").orEmpty().map { it.replace("\\\\.", ".").replace("\\.", ".") }.map { claim ->
          val size = claimSize(namespace, claim)
          of(mapOf("persistentvolumeclaim" to claim)) { t -> if (used) size * used(namespace, claim, t) else size }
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
          // What a pod's container used in the hour before, for the form that sets what it asks for.
          lone != null -> {
            val uses = pods.mapNotNull { containers["$namespace/$it"]?.get(lone) }.map { if ("container_cpu_usage_seconds_total" in q) it.first else it.second }
            val shape = { t: Long -> if ("container_cpu_usage_seconds_total" in q) cpuShape(key, t, loud) else memoryShape(key, t, loud) }
            val hour = { t: Long -> (0L..11L).map { shape(t - it * 300) } }
            if (uses.isEmpty()) emptyList() else listOf(one { t -> if (q.startsWith("max(")) uses.max() * hour(t).max() else uses.average() * hour(t).average() })
          }
          // What each container uses, moving as the chart of the pods together does.
          Prom.BY_CONTAINER in q -> {
            val cpu = "container_cpu_usage_seconds_total" in q
            pods.flatMap { pod ->
              containers["$namespace/$pod"].orEmpty().map { (container, use) ->
                of(mapOf("pod" to pod, "container" to container)) { t -> if (cpu) use.first * cpuShape(key, t, loud) else use.second * memoryShape(key, t, loud) }
              }
            }
          }
          "container_cpu_usage_seconds_total" in q -> listOf(one { t -> cores * cpuShape(key, t, loud) })
          "container_memory_working_set_bytes" in q -> listOf(one { t -> memory * memoryShape(key, t, loud) })
          "container_pressure_io" in q -> listOf(one { t -> pods.maxOf(DemoPodUse::waits) * (0.9 + 0.2 * noise("$key|io", t)) + 9 * backup(t) })
          "container_pressure_memory" in q -> listOf(one { t -> 0.2 + 0.1 * noise("$key|psi", t) })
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

  /** What fired and is over: the load of the daily burst, and the disk of the nightly backup, as [EndedAlerts.QUERY] asks for them. */
  private fun ended(): List<Pair<Map<String, String>, (Long) -> Double>> =
    listOf(
        Triple(mapOf("alertname" to "NodeSystemSaturation", "instance" to "$LOUD_NODE:9100", "severity" to "warning"), 14 * 3600 + 7 * 60L, 14L),
        Triple(mapOf("alertname" to "NodeDiskIOSaturation", "device" to "sda", "instance" to "worker-2:9100", "severity" to "warning"), 2 * 3600 + 12 * 60L, 19L),
      )
      .flatMap { (labels, at, minutes) ->
        // The last time it was over for ten minutes at least.
        fun end(t: Long) = (t - t % DAY + at + minutes * 60).let { if (it > t - 600) it - DAY else it }
        listOf(
          of(labels + (EndedAlerts.EDGE to EndedAlerts.FROM)) { t -> (end(t) - minutes * 60).toDouble() },
          of(labels + (EndedAlerts.EDGE to EndedAlerts.TO)) { t -> end(t).toDouble() },
          of(labels + (EndedAlerts.EDGE to EndedAlerts.MINUTES)) { minutes.toDouble() },
        )
      }

  private fun loudness(machine: String) = if (machine == LOUD_NODE) 3.0 else 0.4

  /** The percent of time tasks waited on memory: one machine short of it all day, the loud one during its burst. */
  private fun memoryPressure(machine: String, t: Long): Double =
    when (machine) {
      SHORT_NODE -> 12.0 + 2 * noise("$machine|psi", t)
      LOUD_NODE -> 0.8 + 0.3 * noise("$machine|psi", t) + 24 * burst(t)
      else -> 0.3 + 0.1 * noise("$machine|psi", t)
    }

  /** How full [mount] of [machine] is, in percent: one machine's data nearly full, the others some way from it. */
  private fun fill(machine: String, mount: String, t: Long): Double {
    val grown = 0.5 * (t - data.capturedAt.epochSecond) / DAY.toDouble()
    return when {
      mount != "/var" -> 3.5
      machine == FULL_NODE -> 88.0 + grown
      else -> 24.0 + abs(machine.hashCode() % 30) + grown
    }
  }

  /** CPU in cores and memory in bytes of each machine, as metrics-server read them at the capture. */
  private val nodes: Map<String, Pair<Double, Double>> by lazy {
    data.list("metrics.k8s.io/v1beta1/nodes").orEmpty().associate { n ->
      val usage = n["usage"] as? JsonObject
      name(n) to ((usage?.text("cpu")?.let(NodeUsageParse::cores) ?: 0.0) to (usage?.text("memory")?.let(NodeUsageParse::bytes) ?: 0.0))
    }
  }

  private fun nodeUsage() = nodes

  /** CPU in cores and memory in bytes of each container of each pod, as metrics-server read them at the capture. */
  private val containers: Map<String, Map<String, Pair<Double, Double>>> by lazy {
    data.list("metrics.k8s.io/v1beta1/pods").orEmpty().associate { p ->
      "${namespace(p)}/${name(p)}" to
        (p["containers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.associate { c ->
          val usage = c["usage"] as? JsonObject
          c.text("name").orEmpty() to ((usage?.text("cpu")?.let(NodeUsageParse::cores) ?: 0.0) to (usage?.text("memory")?.let(NodeUsageParse::bytes) ?: 0.0))
        }
    }
  }

  private val pods: Map<String, Pair<Double, Double>> by lazy { containers.mapValues { (_, c) -> c.values.sumOf { it.first } to c.values.sumOf { it.second } } }

  /** The pods of [namespace] whose whole name is as [names]. */
  private fun madeBy(namespace: String, names: Regex): List<String> = containers.keys.filter { it.startsWith("$namespace/") }.map { it.substringAfter('/') }.filter { names.matches(it) }

  /** A pod metrics-server did not list (not running) uses a little, so its chart is not empty. */
  private fun podUsage(namespace: String, pod: String): Pair<Double, Double> = pods["$namespace/$pod"] ?: (0.002 to 24.0 * MIB)

  private fun restarts(namespace: String, pod: String): Int =
    data.list("v1/pods").orEmpty().firstOrNull { namespace(it) == namespace && name(it) == pod }?.let { p ->
      ((p["status"] as? JsonObject)?.get("containerStatuses") as? JsonArray).orEmpty().sumOf { ((it as? JsonObject)?.text("restartCount"))?.toIntOrNull() ?: 0 }
    } ?: 0

  private fun claimSize(namespace: String, claim: String): Double =
    data.list("v1/persistentvolumeclaims").orEmpty().firstOrNull { namespace(it) == namespace && name(it) == claim }?.let { c -> ((c["status"] as? JsonObject)?.get("capacity") as? JsonObject)?.text("storage")?.let(NodeUsageParse::bytes) } ?: (10.0 * GIB)

  /** How full the kubelets said each claim was at the capture, 0 to 1, by its namespace and name. */
  private val fills: Map<Pair<String, String>, Double> by lazy {
    data.list("v1/nodes").orEmpty().flatMap { n -> ((data.kubelet(name(n), "/stats/summary") as? JsonObject)?.get("pods") as? JsonArray).orEmpty() }
      .flatMap { p -> ((p as? JsonObject)?.get("volume") as? JsonArray).orEmpty() }
      .mapNotNull { v ->
        val vol = v as? JsonObject ?: return@mapNotNull null
        val ref = vol["pvcRef"] as? JsonObject ?: return@mapNotNull null
        val used = vol.text("usedBytes")?.toDoubleOrNull() ?: return@mapNotNull null
        val capacity = vol.text("capacityBytes")?.toDoubleOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        (ref.text("namespace").orEmpty() to ref.text("name").orEmpty()) to used / capacity
      }
      // The first that mounts a claim tells it, as several can.
      .reversed()
      .toMap()
  }

  private fun claims() = fills.keys

  /**
   * How full the claim is at [t], 0 to 1: 2 points more each day, up to what the kubelets said at
   * the capture. The one an alert is about filled faster on its last hours, past 95 % when the
   * alert started, 49 min before the capture.
   */
  private fun used(namespace: String, claim: String, t: Long): Double {
    val ago = (data.capturedAt.epochSecond - t).coerceAtLeast(0)
    val rushed = if (claim == FILLING) 0.0113 * ago.coerceAtMost(RUSH) / ALERTED else 0.0
    return ((fills[namespace to claim] ?: 0.4) - rushed - 0.02 * ago / DAY.toDouble()).coerceIn(0.01, 1.0)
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
    private const val FILLING = "pg-main-1"

    /** Seconds before the capture: when the alert on [FILLING] started, and how long it filled fast. */
    private const val ALERTED = 2966L
    private const val RUSH = 3 * 3600L
    private const val LOUD_NODE = "worker-1"
    private const val LOUD_NAMESPACE = "media"
    private const val SHORT_NODE = "worker-2"
    private const val FULL_NODE = "worker-3"
    private val MOUNTS = listOf("/var", "/system/state")
    private val NODENAME_IS = Regex("""nodename="([^"]+)"""")

    private val NAMESPACE_IS = Regex("""namespace="([^"]+)"""")
    private val POD_IS = Regex("""pod=~"([^"]+)"""")
    private val CONTAINER_IS = Regex("""container="([^"]+)"""")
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
