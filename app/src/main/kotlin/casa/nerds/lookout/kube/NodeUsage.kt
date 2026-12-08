package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.integrations.Series
import kotlinx.serialization.Serializable

/** What a machine uses right now: CPU in cores, memory (working set) in bytes. */
data class NodeUsage(val cpuCores: Double?, val memoryBytes: Double?)

/** Node usage by node name, and where it was read (metrics-server, VictoriaMetrics, Prometheus). */
data class NodeUsages(val source: String, val byNode: Map<String, NodeUsage>)

@Serializable data class NodeMetricsList(val items: List<NodeMetrics> = emptyList())

@Serializable data class NodeMetrics(val metadata: ObjectMeta = ObjectMeta(), val usage: Map<String, String> = emptyMap())

object NodeUsageParse {

  /** A Kubernetes CPU quantity in cores: "2", "250m", "1500u", "123456789n". */
  fun cores(q: String): Double? {
    val (number, scale) =
      when {
        q.endsWith("n") -> q.dropLast(1) to 1e-9
        q.endsWith("u") -> q.dropLast(1) to 1e-6
        q.endsWith("m") -> q.dropLast(1) to 1e-3
        else -> q to 1.0
      }
    return number.toDoubleOrNull()?.times(scale)
  }

  /** A Kubernetes memory or storage quantity in bytes: binary (Ki to Ei) or decimal (k to E) suffixes. */
  fun bytes(q: String): Double? {
    val unit = UNITS.firstOrNull { q.endsWith(it.first) }
    val number = if (unit != null) q.removeSuffix(unit.first) else q
    return number.toDoubleOrNull()?.times(unit?.second ?: 1.0)
  }

  fun fromMetricsServer(list: NodeMetricsList): Map<String, NodeUsage> =
    list.items.associate { it.metadata.name to NodeUsage(it.usage["cpu"]?.let(::cores), it.usage["memory"]?.let(::bytes)) }

  /** Per-node series from [Queries]: the last point of each, keyed by the `node` label. */
  fun fromSeries(cpu: List<Series>, memory: List<Series>): Map<String, NodeUsage> {
    fun last(series: List<Series>) = series.mapNotNull { s -> s.labels["node"]?.let { n -> s.points.lastOrNull()?.let { n to it.value } } }.toMap()
    val cpuBy = last(cpu)
    val memoryBy = last(memory)
    return (cpuBy.keys + memoryBy.keys).associateWith { NodeUsage(cpuBy[it], memoryBy[it]) }
  }

  /** [used] as a whole percent of [total]; null when either is unknown. */
  fun percent(used: Double?, total: Double?): Int? = if (used == null || total == null || total <= 0) null else Math.round(used * 100 / total).toInt()

  /** The whole of each machine, one series per node: the root cgroup of the node in cAdvisor, else node-exporter's count ([Prom.NodeExporter]). */
  object Queries {
    val CPU = "sum by (node) (rate(container_cpu_usage_seconds_total{id=\"/\"}[5m])) or " + Prom.NodeExporter.byNode(Prom.NodeExporter.CPU)
    val MEMORY = "sum by (node) (container_memory_working_set_bytes{id=\"/\"}) or " + Prom.NodeExporter.byNode(Prom.NodeExporter.MEMORY)
  }

  private val UNITS =
    listOf(
      "Ki" to 1024.0,
      "Mi" to 1024.0 * 1024,
      "Gi" to 1024.0 * 1024 * 1024,
      "Ti" to 1024.0 * 1024 * 1024 * 1024,
      "Pi" to 1024.0 * 1024 * 1024 * 1024 * 1024,
      "Ei" to 1024.0 * 1024 * 1024 * 1024 * 1024 * 1024,
      "k" to 1e3,
      "M" to 1e6,
      "G" to 1e9,
      "T" to 1e12,
      "P" to 1e15,
      "E" to 1e18,
    )
}
