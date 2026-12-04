package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

data class Point(val time: Instant, val value: Double)

data class Series(val labels: Map<String, String>, val points: List<Point>)

/**
 * Range queries against VictoriaMetrics or Prometheus through the API server proxy. Both
 * answer the Prometheus HTTP API, VictoriaMetrics cluster under /select/0/prometheus.
 */
class Prom(private val kube: KubeClient, private val integration: Integration) {

  suspend fun range(query: String, window: Duration = Duration.ofHours(1), points: Int = 60): List<Series> {
    val end = Instant.now()
    val start = end.minus(window)
    val step = (window.seconds / points).coerceAtLeast(15)
    val path =
      integration.service!!.proxyPath(
        integration.pathPrefix + "/api/v1/query_range?query=" + URLEncoder.encode(query, "UTF-8") + "&start=${start.epochSecond}&end=${end.epochSecond}&step=$step"
      )
    return parse(kube.get(path, RangeResponse.serializer()))
  }

  companion object {
    fun parse(response: RangeResponse): List<Series> {
      if (response.status != "success") throw IllegalStateException(response.error ?: "query failed")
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

    /** The root cgroup of a node in cAdvisor: the whole machine. */
    fun nodeCpu(node: String) = "sum(rate(container_cpu_usage_seconds_total{id=\"/\",node=\"$node\"}[5m]))"

    fun nodeMemory(node: String) = "sum(container_memory_working_set_bytes{id=\"/\",node=\"$node\"})"
  }
}

@Serializable data class RangeResponse(val status: String = "", val error: String? = null, val data: RangeData = RangeData())

@Serializable data class RangeData(val result: List<RangeResult> = emptyList())

@Serializable data class RangeResult(val metric: Map<String, String> = emptyMap(), val values: JsonArray = JsonArray(emptyList()))
