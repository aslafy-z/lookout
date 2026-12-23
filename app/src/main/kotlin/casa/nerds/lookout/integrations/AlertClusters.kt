package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Kept

/**
 * The names the clusters that send to one Alertmanager go by in the labels of their alerts, by
 * label: [own] those of the cluster looked at, [known] those of any.
 */
data class AlertClusters(val own: Map<String, Set<String>>, val known: Map<String, Set<String>> = emptyMap()) {

  /**
   * [alerts], those of another cluster marked with its name ([AmAlert.elsewhere]). `cluster` names
   * a database or a storage cluster too: a value counts for another cluster only when it is known
   * for one, by [known] or by the Watchdog each cluster sends at all times. The others stay with
   * the cluster looked at, so no alert is left out on a guess. Nor is any when Watchdogs are there
   * and none has a name of [own]: this cluster goes by another name than the one kept for it.
   */
  fun mark(alerts: List<AmAlert>): List<AmAlert> {
    val dogs = alerts.filter { it.name == WATCHDOG }
    val others = own.mapValues { (label, mine) -> dogs.mapNotNull { it.labels[label] }.let { names -> if (names.isNotEmpty() && names.none { it in mine }) emptySet() else (known[label].orEmpty() + names).filter { it.isNotEmpty() }.toSet() - mine } }.filterValues { it.isNotEmpty() }
    if (others.isEmpty()) return alerts
    return Kept.of(alerts.map { a -> others.firstNotNullOfOrNull { (label, names) -> a.labels[label]?.takeIf { it in names } }?.let { a.copy(elsewhere = it) } ?: a }, listOf(alerts))
  }

  companion object {
    /** The alert kube-prometheus-stack has fire at all times: it carries the labels of its cluster and no other. */
    private const val WATCHDOG = "Watchdog"

    /**
     * What tells the clusters apart: the metrics store they share ([held]: the one with
     * the nodes of the cluster looked at, else [picked], the one a person has the charts read), and the external labels
     * its own Prometheus or vmalert puts on each alert ([operated]). Null when neither names this one.
     */
    fun of(held: List<StoreCluster>, picked: StoreCluster?, operated: List<Operated>): AlertClusters? {
      val mine = held.singleOrNull { it.own } ?: picked
      val own = (listOfNotNull(mine?.let { it.label to it.value }) + operated.flatMap { it.clusterLabels.toList() }).groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
      return if (own.isEmpty()) null else AlertClusters(own, held.groupBy({ it.label }, { it.value }).mapValues { it.value.toSet() })
    }
  }
}
