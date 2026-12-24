package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import java.time.Instant

/**
 * What an object of a custom kind owns through ownerReferences, at any depth, as the rows of its
 * Resources tab: what its operator made for it in its namespace (a database's pods, claims,
 * Services and Secrets). Read from the kinds an operator makes ([CHILDREN]) in the object's
 * namespace, names and owners only, and from the pods, with the state the page of each gives. A
 * built-in workload has no such tab: its page lists its pods, ReplicaSets or runs itself.
 */
object Owned {

  /** The kinds a custom object's operator makes in its namespace, besides pods: what its Resources tab reads. */
  val CHILDREN = listOf("Service", "PersistentVolumeClaim", "Secret", "ConfigMap", "ServiceAccount", "Deployment", "StatefulSet", "ReplicaSet", "Job", "PodDisruptionBudget")

  /** Whether the page of [kind] of [group] has the tab: a custom kind, of no group of Kubernetes' own APIs. */
  fun reads(kind: String, group: String?): Boolean = !group.isNullOrEmpty() && !group.endsWith(".k8s.io") && group !in KUBERNETES && ResourceTypes.forKind(kind)?.group != group

  /** The groups of Kubernetes' own APIs not named `*.k8s.io`. */
  private val KUBERNETES = setOf("apps", "batch", "policy", "autoscaling")

  /**
   * The objects of [others] and the [pods] that the object of [uid] owns, at any depth, one row
   * each, a pod with its state ([Managed.pod]). Null when it owns none.
   */
  fun of(uid: String, others: List<IndexedObject>, pods: List<KubePod>, now: Instant): Managed? {
    if (uid.isEmpty()) return null
    val byUid = pods.associateBy { it.metadata.uid }
    val children = HashMap<String, MutableList<IndexedObject>>()
    (others + pods.map(::indexed)).forEach { o -> o.owners.forEach { children.getOrPut(it) { mutableListOf() } += o } }
    val found = ArrayList<IndexedObject>()
    val seen = hashSetOf(uid)
    val next = ArrayDeque(listOf(uid))
    while (next.isNotEmpty()) children[next.removeFirst()]?.forEach { c -> if (c.uid.isNotEmpty() && seen.add(c.uid)) { found += c; next += c.uid } }
    val rows =
      found.map { o ->
        val target = ObjectKey(o.kind, o.namespace, o.name, o.group)
        // Only a pod has its state told here; a claim's fill comes from the kubelets ([filled]).
        byUid[o.uid]?.let { Managed.pod(it, target, now) } ?: ManagedRow(o.group ?: ResourceTypes.forKind(o.kind)?.group.orEmpty(), o.kind, o.namespace, o.name, RowHealth.OK, target = target)
      }
    if (rows.isEmpty()) return null
    return Managed(Managed.sorted(rows), txt(R.string.managed_source_lookout))
  }

  /**
   * [managed] with the claims of [use] that fill up as Now tells them ([Attention.volumes]): amber
   * from [Attention.VOLUME_WARN] %, red once writes are about to fail, their fill under the name.
   */
  fun filled(managed: Managed, use: VolumeUse): Managed {
    val filling = Attention.volumes(use).filterIsInstance<AttentionItem.VolumeFilling>().associateBy { it.namespace to it.name }
    if (managed.rows.none { it.claim && (it.namespace to it.name) in filling }) return managed
    val rows =
      managed.rows.map { r ->
        val f = filling[r.namespace to r.name]?.takeIf { r.claim } ?: return@map r
        val inodes = f.inodePercent?.takeIf { it >= Attention.VOLUME_WARN }?.let { txt(R.string.now_volume_inodes, it) }
        r.copy(health = if (f.severity == Severity.FAIL) RowHealth.FAIL else RowHealth.WARN, message = listOfNotNull(txt(R.string.owned_claim_full, f.percent), inodes).joined(" · "), tags = r.tags + ManagedFilter.LOOK)
      }
    return managed.copy(rows = Managed.sorted(rows))
  }

  /** Whether [managed] holds a claim, whose fill [filled] tells. */
  fun hasClaim(managed: Managed): Boolean = managed.rows.any { it.claim }

  private val ManagedRow.claim: Boolean
    get() = kind == "PersistentVolumeClaim" && group.isEmpty()

  /** The pods of [namespace] in [pods], the cluster's own list. Null while it is read; none when it cannot be. */
  fun pods(namespace: String, pods: Loaded<List<PodSummary>>): List<KubePod>? = (pods.value ?: emptyList<PodSummary>().takeIf { pods.error != null })?.filter { it.namespace == namespace }?.map { it.asPod() }

  /**
   * Of [pods], those of [managed] that run without being ready and do not say since when, which a
   * line of the pod list never does: read whole, they tell whether it lasts.
   */
  fun undated(managed: Managed?, pods: List<KubePod>): List<KubePod> {
    val unsettled = managed?.rows.orEmpty().filter { it.kind == "Pod" && it.health == RowHealth.PENDING }.mapTo(HashSet()) { it.name }
    return pods.filter { it.metadata.name in unsettled && it.status.phase == "Running" && it.metadata.deletionTimestamp == null && it.notReadySince == null }.take(Attention.DETAILED)
  }

  private fun indexed(p: KubePod) = IndexedObject("Pod", p.metadata.namespace, p.metadata.name, uid = p.metadata.uid, owners = p.metadata.ownerReferences.map { it.uid })
}
