package casa.nerds.lookout.integrations

import java.time.Duration
import kotlinx.serialization.Serializable

/**
 * One cluster of a metrics store that holds several: [value] of [label] tells its series, empty
 * for those without the label. [own] says that a node of the cluster looked at is among them.
 */
@Serializable
data class StoreCluster(val label: String, val value: String, val own: Boolean = false) {
  /** What a selector asks for the series of this cluster alone; an empty value takes those without the label. */
  val matcher: String
    get() = "$label=\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}

/** The [clusters] found in the metrics store [store] ([Integration.id]); none when it holds one only. */
@Serializable data class StoreClusters(val store: String, val clusters: List<StoreCluster>)

/**
 * A metrics store several clusters write to, as a central Mimir or VictoriaMetrics is. Objects of
 * one name are in all of them, and a query that does not say which cluster adds them up.
 */
object SharedStore {
  /** The labels collectors tell clusters apart by, the most common first. */
  internal val LABELS = listOf("cluster", "k8s_cluster", "cluster_name", "k8s_cluster_name", "kubernetes_cluster")

  /** The choice that reads the whole store on purpose. */
  const val EVERY = "*"

  /** A node name is asked about for this many nodes at most: enough to tell a cluster by. */
  private const val NODES = 20

  private const val TIMEOUT_MS = 3_000L

  /** The nodes the store knows, counted by cluster; those named [nodes] alone when there are some. */
  fun query(nodes: List<String> = emptyList()): String {
    val named = if (nodes.isEmpty()) "" else "{node=~\"" + nodes.take(NODES).joinToString("|") { it.replace(".", "\\\\.") } + "\"}"
    return "count by (${LABELS.joinToString(", ")}) (kube_node_info$named)"
  }

  /** The clusters of the store [prom] asks, the ones that have one of [nodes] marked as own. */
  suspend fun clusters(prom: Prom, nodes: List<String>): List<StoreCluster> {
    val all = prom.range(query(), WINDOW, points = 1, timeoutMs = TIMEOUT_MS)
    if (all.size < 2 || nodes.isEmpty()) return of(all, emptyList())
    return of(all, prom.range(query(nodes), WINDOW, points = 1, timeoutMs = TIMEOUT_MS))
  }

  private val WINDOW: Duration = Duration.ofMinutes(5)

  /** The clusters among [all], the answer to [query]; [own] is the answer for the nodes of the cluster looked at. */
  fun of(all: List<Series>, own: List<Series>): List<StoreCluster> {
    fun values(series: List<Series>, label: String) = series.map { it.labels[label].orEmpty() }.distinct()
    val label = LABELS.firstOrNull { values(all, it).size > 1 } ?: return emptyList()
    val mine = values(own, label)
    return values(all, label).sorted().map { StoreCluster(label, it, own = it in mine) }
  }

  /**
   * The cluster to ask for among [clusters]: the one [choice] names (its [StoreCluster.matcher]), none for
   * [EVERY], and without a choice the only one with nodes of the cluster looked at. Null when
   * nothing tells: names shared by several clusters are no proof.
   */
  fun pick(clusters: List<StoreCluster>, choice: String?): StoreCluster? =
    if (choice == EVERY) null else clusters.firstOrNull { it.matcher == choice } ?: clusters.singleOrNull { it.own }

  /**
   * [store] when what it answers is known to be of this cluster alone: it is asked for it by name, or
   * [held] says that no other cluster writes to it. An object of one name in another cluster is not this one's.
   */
  fun own(store: Integration?, held: StoreClusters?): Integration? =
    store?.takeIf { it.within != null || (held != null && held.store == it.id && held.clusters.size < 2) }

  /** [query], one of Lookout's own, with [matcher] on every series it reads. */
  fun within(query: String, matcher: String): String {
    val out = StringBuilder()
    var i = 0

    /** Copies up to and with the [close] that ends what opens at [i], whatever its strings hold. */
    fun through(close: Char) {
      do {
        val c = query[i]
        if (c == '"') string(query, i).let { end -> out.append(query, i, end).also { i = end } } else out.append(c).also { i++ }
        if (c == close) return
      } while (i < query.length)
    }

    while (i < query.length) {
      val c = query[i]
      when {
        c == '"' -> string(query, i).let { end -> out.append(query, i, end).also { i = end } }
        c == '[' -> through(']')
        c == '{' -> {
          out.append('{').append(matcher)
          i++
          if (query.getOrNull(i) != '}') out.append(',')
          through('}')
        }
        c.isDigit() -> while (i < query.length && query[i].isLetterOrDigit()) out.append(query[i++])
        isName(c) -> {
          val end = (i until query.length).firstOrNull { !isName(query[it]) } ?: query.length
          val word = query.substring(i, end)
          out.append(word)
          i = end
          val next = query.drop(end).trimStart().firstOrNull()
          when {
            word in LISTS -> if (next == '(') through(')')
            // A function, an aggregation, an operator: not a series. One with a selector gets it there.
            word in WORDS || next == '(' || query.getOrNull(end) == '{' -> Unit
            else -> out.append('{').append(matcher).append('}')
          }
        }
        else -> out.append(query[i++])
      }
    }
    return out.toString()
  }

  private fun isName(c: Char) = c.isLetterOrDigit() || c == '_' || c == ':'

  /** The index after the string that starts at [start] in [query]. */
  private fun string(query: String, start: Int): Int {
    var i = start + 1
    while (i < query.length && query[i] != '"') i += if (query[i] == '\\') 2 else 1
    return (i + 1).coerceAtMost(query.length)
  }

  /** What a list of labels follows. */
  private val LISTS = setOf("by", "without", "on", "ignoring", "group_left", "group_right")

  private val WORDS = setOf("sum", "max", "min", "avg", "count", "group", "topk", "bottomk", "quantile", "stddev", "stdvar", "or", "and", "unless", "bool", "offset")
}
