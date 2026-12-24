package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt

/**
 * On how many machines and zones the copies of a workload run, which tells whether it survives the
 * loss of one. [narrow] when a single machine, or a single zone of several, holds them all.
 */
data class PodSpread(val said: Txt, val narrow: Boolean) {
  companion object {
    /** The kinds whose copies may run anywhere: a DaemonSet has one per machine, a Job ends. */
    val KINDS = setOf("Deployment", "StatefulSet", "ReplicaSet")

    /** The spread of the [pods] that run among the [nodes] of the cluster; null with fewer than two copies, with a single machine to run on, or while the machines were not read, as there may be one only. */
    fun of(pods: List<KubePod>, nodes: List<KubeNode>): PodSpread? {
      val on = pods.filter { it.status.phase == "Running" && it.metadata.deletionTimestamp == null }.mapNotNull { it.spec.nodeName }
      if (on.size < 2 || nodes.size < 2) return null
      val machines = on.distinct()
      if (machines.size == 1) return PodSpread(txt(R.string.spread_only, machines.single()), narrow = true)
      val zoneOf = nodes.mapNotNull { n -> n.metadata.labels[Fleet.ZONE]?.let { n.metadata.name to it } }.toMap()
      val zones = machines.map { zoneOf[it] }.distinct()
      // A machine without a zone, or a cluster of one zone: the zones tell nothing.
      val told = zones.filterNotNull().takeIf { null !in zones && zoneOf.values.distinct().size > 1 }
      val zone = told?.let { if (it.size == 1) txt(R.string.spread_only, it.single()) else plural(R.plurals.spread_zones, it.size, it.size) }
      return PodSpread(listOfNotNull(plural(R.plurals.spread_machines, machines.size, machines.size), zone).joined(" · "), narrow = told?.size == 1)
    }
  }
}
