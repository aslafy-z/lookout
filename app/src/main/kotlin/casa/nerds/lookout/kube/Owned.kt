package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/**
 * What an object of a custom kind owns through ownerReferences, at any depth, as the rows of its
 * Resources tab: what its operator made for it in its namespace (a database's pods, claims,
 * Services and Secrets). Read from the kinds an operator makes ([CHILDREN]) in the object's
 * namespace, names and owners only, the pods whole for the problem Lookout sees on each. A
 * built-in workload has no such tab: its page lists its pods, ReplicaSets or runs itself.
 */
object Owned {

  /** The kinds a custom object's operator makes in its namespace: what its Resources tab reads. */
  val CHILDREN = listOf("Pod", "Service", "PersistentVolumeClaim", "Secret", "ConfigMap", "ServiceAccount", "Deployment", "StatefulSet", "ReplicaSet", "Job", "PodDisruptionBudget")

  /** Whether the page of [kind] of [group] has the tab: a kind Lookout does not build in. */
  fun reads(kind: String, group: String): Boolean = ResourceTypes.forKind(kind)?.group != group

  /**
   * The objects of [objects] that the object of [uid] owns, at any depth, one row each, a pod
   * that fails in the failing color. Null when it owns none.
   */
  fun of(uid: String, objects: List<IndexedObject>): Managed? {
    if (uid.isEmpty()) return null
    val children = HashMap<String, MutableList<IndexedObject>>()
    objects.forEach { o -> o.owners.forEach { children.getOrPut(it) { mutableListOf() } += o } }
    val found = ArrayList<IndexedObject>()
    val seen = hashSetOf(uid)
    val next = ArrayDeque(listOf(uid))
    while (next.isNotEmpty()) children[next.removeFirst()]?.forEach { c -> if (c.uid.isNotEmpty() && seen.add(c.uid)) { found += c; next += c.uid } }
    val rows =
      found.map { o ->
        val group = o.group ?: ResourceTypes.forKind(o.kind)?.group.orEmpty()
        val target = ObjectKey(o.kind, o.namespace, o.name, o.group)
        val problem = o.problem
        if (problem != null) ManagedRow(group, o.kind, o.namespace, o.name, if (o.kind == "Pod") RowHealth.FAIL else RowHealth.WARN, message = raw(problem), tags = setOf(ManagedFilter.LOOK), target = target)
        else ManagedRow(group, o.kind, o.namespace, o.name, RowHealth.OK, target = target)
      }
    if (rows.isEmpty()) return null
    return Managed(Managed.sorted(rows), txt(R.string.managed_source_lookout))
  }

  /** A pod as [of] reads it: its owners and the problem Lookout sees on it. */
  fun pod(p: KubePod): IndexedObject = IndexedObject("Pod", p.metadata.namespace, p.metadata.name, p.metadata.labels, problem = p.problem, uid = p.metadata.uid, owners = p.metadata.ownerReferences.map { it.uid })
}
