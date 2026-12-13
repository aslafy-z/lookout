package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Prom
import casa.nerds.lookout.integrations.Series
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.serialization.Serializable

/**
 * What a machine uses right now: CPU in cores, memory (working set) in bytes. A metrics store
 * with node-exporter also tells the percent of time tasks waited on memory ([memoryPressure])
 * and how full its fullest filesystem is ([fullest], percent), which the Machines row warns of.
 */
data class NodeUsage(val cpuCores: Double?, val memoryBytes: Double?, val memoryPressure: Double? = null, val fullest: Double? = null) {
  companion object {
    /** Memory pressure (percent of time tasks waited on memory) from which the Machines row warns. */
    const val PRESSURE_WARN = 10.0

    /** How full a filesystem is (percent) when the Machines row warns of it: where a usage bar turns amber. */
    const val FULL_WARN = 85.0
  }

  /** The store says the machine runs short: tasks wait on memory, or a filesystem fills up. */
  val short: Boolean
    get() = (memoryPressure ?: 0.0) >= PRESSURE_WARN || (fullest ?: 0.0) >= FULL_WARN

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

/** What the metrics store named [name] read of every node. */
data class StoredUsage(val name: String, val usage: Map<String, NodeUsage>)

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

  /**
   * What is shown while a read is on its way: what came of it so far, [store] from [storeName]
   * and metrics-server's [served] (null while asked), over [shown], what the last read showed. A
   * node a store read last time keeps those numbers until the store answers again, so a refresh
   * does not swap them to metrics-server's and back.
   */
  fun interim(shown: NodeUsages?, storeName: String?, store: Map<String, NodeUsage>?, served: Map<String, NodeUsage>?): NodeUsages {
    val now = choose(storeName, store, served)
    val byNode = shown?.byNode.orEmpty().toMutableMap()
    val sourceOf = shown?.sourceOf.orEmpty().toMutableMap()
    now.byNode.forEach { (node, usage) ->
      val source = now.sourceOf.getValue(node)
      val storeShown = sourceOf[node]?.let { it != METRICS_SERVER } == true
      if (source == METRICS_SERVER && storeShown) return@forEach
      byNode[node] = usage
      sourceOf[node] = source
    }
    return NodeUsages(byNode, sourceOf)
  }

  /**
   * The read once both answered: [stored] (null without a store) and [served] (null where
   * metrics-server is not served). Without a store answer, metrics-server's failure is the one
   * told, then the store's, then that neither is there.
   */
  fun settle(stored: Result<StoredUsage?>, served: Result<Map<String, NodeUsage>?>): NodeUsages {
    val store = stored.getOrNull()
    val server = served.getOrNull()
    if (store == null || store.usage.isEmpty()) {
      served.exceptionOrNull()?.let { throw it }
      if (server == null) throw stored.exceptionOrNull() ?: TxtException(txt(R.string.metrics_no_source))
    }
    return choose(store?.name, store?.usage, server)
  }

  /**
   * Asks the metrics store ([store], null without one) and metrics-server ([server]) at once.
   * metrics-server is one light call and the store's queries take longer, so whichever answers
   * first is shown at once ([show], over [shown], see [interim]), and the store's numbers
   * replace metrics-server's when they come, so they agree with the charts. A store that
   * answers for every node of [nodes] ends the read without waiting for metrics-server.
   */
  suspend fun progressive(
    shown: NodeUsages?,
    nodes: () -> Collection<String>?,
    show: (NodeUsages) -> Unit,
    store: suspend () -> StoredUsage?,
    server: suspend () -> Map<String, NodeUsage>?,
  ): NodeUsages = coroutineScope {
    val stored = async { attempt { store() } }
    val served = async { attempt { server() } }
    val storeFirst = select { stored.onAwait { true }; served.onAwait { false } }
    if (!storeFirst) served.await().getOrNull()?.let { show(interim(shown, null, null, it)) }
    val st = stored.await()
    val read = st.getOrNull()
    if (!needsServer(read?.usage, nodes())) {
      served.cancel()
      return@coroutineScope choose(read?.name, read?.usage, null)
    }
    if (storeFirst && read != null && read.usage.isNotEmpty()) show(interim(shown, read.name, read.usage, null))
    settle(st, served.await())
  }

  /** [read]'s answer or failure; a timeout inside it is a failure, only the read being cancelled ends it. */
  private suspend fun <T> CoroutineScope.attempt(read: suspend () -> T): Result<T> =
    try {
      Result.success(read())
    } catch (e: Exception) {
      if (e is CancellationException && !isActive) throw e
      Result.failure(e)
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

  /** Per-node series from [Queries]: the last point of each, keyed by the `node` label. A node with only [pressure] or [fullest] is not one of them. */
  fun fromSeries(cpu: List<Series>, memory: List<Series>, pressure: List<Series> = emptyList(), fullest: List<Series> = emptyList()): Map<String, NodeUsage> {
    fun last(series: List<Series>) = series.mapNotNull { s -> s.labels["node"]?.let { n -> s.points.lastOrNull { !it.value.isNaN() }?.let { n to it.value } } }.toMap()
    val cpuBy = last(cpu)
    val memoryBy = last(memory)
    val pressureBy = last(pressure)
    val fullestBy = last(fullest)
    return (cpuBy.keys + memoryBy.keys).associateWith { NodeUsage(cpuBy[it], memoryBy[it], pressureBy[it], fullestBy[it]) }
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
