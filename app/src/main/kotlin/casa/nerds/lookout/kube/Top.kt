package casa.nerds.lookout.kube

import kotlinx.serialization.Serializable

@Serializable data class PodMetricsList(val items: List<PodMetrics> = emptyList())

/** One pod as metrics-server reports it: the usage of each container. */
@Serializable data class PodMetrics(val metadata: ObjectMeta = ObjectMeta(), val containers: List<ContainerMetrics> = emptyList())

@Serializable data class ContainerMetrics(val name: String = "", val usage: Map<String, String> = emptyMap())

/** What `kubectl top` shows: usage right now, from metrics-server. */
object Top {

  /**
   * CPU in cores and memory in bytes of each pod of [pods] that [list] reports, summed over its
   * containers, in the order of [pods]. A pod metrics-server has not sampled yet is left out.
   */
  fun pods(list: PodMetricsList, pods: List<String>): List<Pair<String, NodeUsage>> {
    val byName = list.items.associateBy { it.metadata.name }
    return pods.mapNotNull { name ->
      byName[name]?.let { m ->
        name to NodeUsage(sum(m.containers.map { it.usage["cpu"]?.let(NodeUsageParse::cores) }), sum(m.containers.map { it.usage["memory"]?.let(NodeUsageParse::bytes) }))
      }
    }
  }

  /** The usage of a node, CPU in cores and memory in bytes. */
  fun node(m: NodeMetrics): NodeUsage = NodeUsage(m.usage["cpu"]?.let(NodeUsageParse::cores), m.usage["memory"]?.let(NodeUsageParse::bytes))

  /** The sum of [values]; null when none is known. */
  fun sum(values: List<Double?>): Double? = values.filterNotNull().takeIf { it.isNotEmpty() }?.sum()
}
