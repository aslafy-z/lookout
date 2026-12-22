package casa.nerds.lookout.integrations

/**
 * The names the clusters that send to one Alertmanager go by in the labels of their alerts, by
 * label: [own] those of the cluster looked at, [known] those of any.
 */
data class AlertClusters(val own: Map<String, Set<String>>, val known: Map<String, Set<String>> = emptyMap()) {

  /**
   * [alerts], those of another cluster marked with its name ([AmAlert.elsewhere]). `cluster` names
   * a database or a storage cluster too: a value counts for another cluster only when it is known
   * for one, by [known] or by the Watchdog each cluster sends at all times. The others stay with
   * the cluster looked at, so no alert is left out on a guess.
   */
  fun mark(alerts: List<AmAlert>): List<AmAlert> {
    val dogs = alerts.filter { it.name == WATCHDOG }
    val others = own.mapValues { (label, mine) -> (known[label].orEmpty() + dogs.mapNotNull { it.labels[label] }).filter { it.isNotEmpty() }.toSet() - mine }.filterValues { it.isNotEmpty() }
    if (others.isEmpty()) return alerts
    return alerts.map { a -> others.firstNotNullOfOrNull { (label, names) -> a.labels[label]?.takeIf { it in names } }?.let { a.copy(elsewhere = it) } ?: a }
  }

  companion object {
    /** The alert kube-prometheus-stack has fire at all times: it carries the labels of its cluster and no other. */
    private const val WATCHDOG = "Watchdog"

    /**
     * What tells the clusters apart: the metrics store they share ([held], of which [picked] is
     * the one read, else the one with the nodes of the cluster looked at), and the external labels
     * its own Prometheus or vmalert puts on each alert ([operated]). Null when neither names this one.
     */
    fun of(held: List<StoreCluster>, picked: StoreCluster?, operated: List<Operated>): AlertClusters? {
      val mine = picked ?: held.singleOrNull { it.own }
      val own = (listOfNotNull(mine?.let { it.label to it.value }) + operated.flatMap { it.clusterLabels.toList() }).groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
      return if (own.isEmpty()) null else AlertClusters(own, held.groupBy({ it.label }, { it.value }).mapValues { it.value.toSet() })
    }
  }
}
