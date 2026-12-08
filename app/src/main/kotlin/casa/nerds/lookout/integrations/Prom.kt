package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

data class Point(val time: Instant, val value: Double)

data class Series(val labels: Map<String, String>, val points: List<Point>)

/** How far back a chart looks; [label] is how the chart names it. */
enum class MetricWindow(val label: String, val duration: Duration) {
  HOUR("1 h", Duration.ofHours(1)),
  HOURS_6("6 h", Duration.ofHours(6)),
  DAY("24 h", Duration.ofDays(1)),
  WEEK("7 d", Duration.ofDays(7));

  /**
   * How many bars a chart of counts draws: each at least 5 minutes wide, so an increase over one
   * bar spans several scrapes, and bars that do not overlap add up to the window.
   */
  val bars: Int
    get() = (duration.seconds / 300).coerceAtMost(24).toInt()

  /** Seconds between two points of a chart of [points] points, as [Prom.range] asks for them. */
  fun step(points: Int = Prom.POINTS): Long = (duration.seconds / points).coerceAtLeast(15)

  /**
   * [query] with its 5 minute rate widened to the step on long windows, so each point
   * averages the time it stands for instead of sampling 5 minutes of it.
   */
  fun stretch(query: String, points: Int = Prom.POINTS): String {
    val step = step(points)
    return if (step <= 300) query else query.replace("[5m]", "[${step}s]")
  }
}

/**
 * Range queries against VictoriaMetrics, Mimir or Prometheus through the API server proxy. All
 * answer the Prometheus HTTP API, VictoriaMetrics cluster under /select/0/prometheus and Mimir
 * under /prometheus, for the tenant its integration names in a header.
 */
class Prom(private val kube: KubeClient, private val integration: Integration) {

  suspend fun range(query: String, window: Duration = Duration.ofHours(1), points: Int = POINTS, timeoutMs: Long = TIMEOUT_MS): List<Series> {
    val end = Instant.now()
    val start = end.minus(window)
    val step = (window.seconds / points).coerceAtLeast(15)
    val path =
      integration.service!!.proxyPath(
        integration.pathPrefix + "/api/v1/query_range?query=" + URLEncoder.encode(query, "UTF-8") + "&start=${start.epochSecond}&end=${end.epochSecond}&step=$step"
      )
    val response =
      try {
        // A metrics backend missing storage nodes holds queries open; giving up frees its queue.
        withTimeout(timeoutMs) { kube.get(path, RangeResponse.serializer(), integration.headers) }
      } catch (e: TimeoutCancellationException) {
        throw StoreUnreachable(txt(R.string.metrics_store_timeout, integration.kind.title, timeoutMs / 1000))
      } catch (e: KubeApiException) {
        // The API server answers 503 itself when no pod backs the Service; otherwise 429 and 503
        // are the store saying it is overloaded.
        if (e.code == 503 && "no endpoints" in e.message.orEmpty()) throw StoreUnreachable(txt(R.string.log_store_no_pod, integration.kind.title))
        if (e.code == 429 || e.code == 503) throw StoreUnreachable(txt(R.string.log_store_overloaded, integration.kind.title, e.code))
        throw e
      }
    return parse(response)
  }

  companion object {
    const val TIMEOUT_MS = 20_000L
    const val POINTS = 60

    fun parse(response: RangeResponse): List<Series> {
      if (response.status != "success") throw TxtException(response.error?.let(::raw) ?: txt(R.string.log_store_query_failed))
      return response.data.result.map { r ->
        Series(
          r.metric,
          r.values.mapNotNull { v ->
            val pair = v as? JsonArray ?: return@mapNotNull null
            val t = (pair.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val value = (pair.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
            Point(Instant.ofEpochMilli((t * 1000).toLong()), value)
          },
        )
      }
    }

    /**
     * A label matcher for an exact set of pods: `pod=~"a|b"`. Pod names only hold letters,
     * digits, '-' and '.', so the dot is the one regex character to escape, doubled for the
     * PromQL string.
     */
    fun podMatcher(pods: List<String>): String = "pod=~\"" + pods.joinToString("|") { it.replace(".", "\\\\.") } + "\""

    fun cpu(namespace: String, podMatcher: String) =
      "sum(rate(container_cpu_usage_seconds_total{namespace=\"$namespace\",$podMatcher,container!=\"\",container!=\"POD\"}[5m]))"

    fun memory(namespace: String, podMatcher: String) =
      "sum(container_memory_working_set_bytes{namespace=\"$namespace\",$podMatcher,container!=\"\",container!=\"POD\"})"

    /** Bytes per second into the pods; cAdvisor counts a pod's network once, on its sandbox, per interface. */
    fun networkReceive(namespace: String, podMatcher: String) = "sum(rate(container_network_receive_bytes_total{namespace=\"$namespace\",$podMatcher}[5m]))"

    fun networkTransmit(namespace: String, podMatcher: String) = "sum(rate(container_network_transmit_bytes_total{namespace=\"$namespace\",$podMatcher}[5m]))"

    private const val RESTARTS = "kube_pod_container_status_restarts_total"

    /** Container restarts within each step, from kube-state-metrics. */
    fun restarts(namespace: String, podMatcher: String) = "sum(increase($RESTARTS{namespace=\"$namespace\",$podMatcher}[5m]))"

    /** Answers a series when kube-state-metrics is scraped at all, whatever the pods asked about. */
    const val RESTARTS_KNOWN = "count($RESTARTS)"

    /** A label matcher for an exact set of claims, escaped like [podMatcher]. */
    fun claimMatcher(claims: List<String>): String = "persistentvolumeclaim=~\"" + claims.joinToString("|") { it.replace(".", "\\\\.") } + "\""

    /** What the kubelet measures of each claim a pod mounts; pods sharing a claim report the same. */
    fun volumeUsed(namespace: String, claimMatcher: String) = "max by (persistentvolumeclaim) (kubelet_volume_stats_used_bytes{namespace=\"$namespace\",$claimMatcher})"

    fun volumeCapacity(namespace: String, claimMatcher: String) = "max by (persistentvolumeclaim) (kubelet_volume_stats_capacity_bytes{namespace=\"$namespace\",$claimMatcher})"

    /**
     * The whole machine: the root cgroup of its node in cAdvisor, else what node-exporter
     * counts, where the kubelet's scrape drops cgroups without a pod (kube-prometheus-stack).
     */
    fun nodeCpu(node: String) = "sum(rate(container_cpu_usage_seconds_total{id=\"/\",node=\"$node\"}[5m])) or sum(${NodeExporter.CPU} * ${NodeExporter.on(node)})"

    fun nodeMemory(node: String) = "sum(container_memory_working_set_bytes{id=\"/\",node=\"$node\"}) or sum(${NodeExporter.MEMORY} * ${NodeExporter.on(node)})"
  }

  /**
   * What node-exporter counts of a machine, joined to its Node by the host name the machine
   * reports (`node_uname_info`), which is the Node's name. CPU is the time not idle, waiting on
   * disks or stolen by the hypervisor, as cAdvisor counts it; memory is what the kernel cannot
   * give back.
   */
  object NodeExporter {
    const val CPU = "rate(node_cpu_seconds_total{mode!~\"idle|iowait|steal\"}[5m])"
    const val MEMORY = "(node_memory_MemTotal_bytes - node_memory_MemAvailable_bytes)"
    private const val JOIN = "on(instance) group_left(nodename) node_uname_info"

    /** The join to the machine of [node] alone. */
    fun on(node: String) = "$JOIN{nodename=\"$node\"}"

    /** [series] of every machine, labelled `node` like cAdvisor's. */
    fun byNode(series: String) = "sum by (node) (label_replace($series * $JOIN, \"node\", \"\$1\", \"nodename\", \"(.*)\"))"
  }
}

@Serializable data class RangeResponse(val status: String = "", val error: String? = null, val data: RangeData = RangeData())

@Serializable data class RangeData(val result: List<RangeResult> = emptyList())

@Serializable data class RangeResult(val metric: Map<String, String> = emptyMap(), val values: JsonArray = JsonArray(emptyList()))
