package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.integrations.Series
import kotlinx.serialization.Serializable

/** What a machine uses right now: CPU in cores, memory (working set) in bytes. */
data class NodeUsage(val cpuCores: Double?, val memoryBytes: Double?) {
  /** Both numbers are known. */
  val complete: Boolean
    get() = cpuCores != null && memoryBytes != null
}

/**
 * Node usage by node name, and where each node's was read: the name of a metrics store
 * (VictoriaMetrics, Prometheus, Mimir) or [NodeUsageParse.METRICS_SERVER].
 */
data class NodeUsages(val byNode: Map<String, NodeUsage>, val sourceOf: Map<String, String>) {
  /** The sources in use, the one that read the most nodes first. */
  val sources: List<String> = sourceOf.values.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
}

@Serializable data class NodeMetricsList(val items: List<NodeMetrics> = emptyList())

@Serializable data class NodeMetrics(val metadata: ObjectMeta = ObjectMeta(), val usage: Map<String, String> = emptyMap())

object NodeUsageParse {

  const val METRICS_SERVER = "metrics-server"

  /**
   * Whether metrics-server is still to be asked after the metrics store read [store] (null when
   * there is no store or it failed): it read nothing, left out a node of [nodes], or one of the
   * two numbers of a node.
   */
  fun needsServer(store: Map<String, NodeUsage>?, nodes: Collection<String>?): Boolean =
    store.isNullOrEmpty() || store.values.any { !it.complete } || nodes.orEmpty().any { it !in store }

  /**
   * Each node's usage from the metrics store named [storeName], so the numbers agree with its
   * charts; else from metrics-server ([served]); else the part the store read of it.
   */
  fun choose(storeName: String?, store: Map<String, NodeUsage>?, served: Map<String, NodeUsage>?): NodeUsages {
    val byNode = mutableMapOf<String, NodeUsage>()
    val sourceOf = mutableMapOf<String, String>()
    (store.orEmpty().keys + served.orEmpty().keys).forEach { node ->
      val stored = store?.get(node)
      val server = served?.get(node)
      val (usage, source) =
        when {
          stored != null && storeName != null && (stored.complete || server == null) -> stored to storeName
          server != null -> server to METRICS_SERVER
          else -> return@forEach
        }
      byNode[node] = usage
      sourceOf[node] = source
    }
    return NodeUsages(byNode, sourceOf)
  }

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
