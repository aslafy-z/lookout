package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.ManagedRow
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.RowHealth
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import kotlinx.serialization.json.contentOrNull

/**
 * What Lookout's own reads tell of the objects an owner that keeps no state of them names: the
 * manifest of a Helm release, the inventory of a Flux Kustomization. Each object is a row of the
 * owner's Resources tab with what Search's index holds of it ([Index]): the problem Lookout sees
 * on it, or, when the index read every object of its kind, that it is missing.
 */
object ManagedIndex {

  /**
   * Search's index of the cluster: its [objects], [complete] when this run read every kind of it,
   * none refused, and [readAt], when its oldest list was read. An object it does not hold is then
   * not there, in a namespace it holds objects of that kind in: credentials that may read a kind in
   * some namespaces only leave the others out without a refusal. [pods] are those among the
   * objects, for the state of each.
   */
  class Index(objects: List<IndexedObject>, val complete: Boolean, val readAt: Instant? = null, pods: List<KubePod> = emptyList()) {
    internal val pods: Map<Pair<String, String>, KubePod> = pods.associateBy { it.metadata.namespace.orEmpty() to it.metadata.name }
    internal val byKey: Map<Triple<String, String, String>, IndexedObject> = objects.associateBy { Triple(it.kind, it.namespace.orEmpty(), it.name) }
    private val namespaces: Map<String, Set<String>> = objects.filter { it.namespace != null }.groupBy({ it.kind }, { it.namespace!! }).mapValues { it.value.toHashSet() }

    /**
     * Whether the object of [kind] of [group] in [namespace] would be in the index if it were in the
     * cluster, the index read after [since], when its owner last put it there.
     */
    internal fun lists(group: String, kind: String, namespace: String?, since: Instant?): Boolean =
      complete &&
        (group to kind) in LISTED &&
        kind !in GONE &&
        (since == null || readAt == null || readAt.isAfter(since)) &&
        (namespace == null || namespace in namespaces[kind].orEmpty())
  }

  /** The objects a Helm release's manifest names, opening the page [keyOf] gives, each with what [index] holds of it; [since] is when the release last changed. */
  fun helm(objects: List<HelmObject>, keyOf: (HelmObject) -> ObjectKey?, index: Index?, since: Instant? = null): Managed {
    val rows =
      objects.map { o ->
        val key = keyOf(o)
        // The page's key knows whether the kind is namespaced: a cluster-wide object has no namespace, whatever its manifest says.
        row(o.group, o.kind, if (key != null) key.namespace else o.namespace, o.name, key, index, since)
      }
    return Managed(Managed.sorted(rows), txt(R.string.managed_source_lookout))
  }

  /**
   * The inventory of a Flux Kustomization ([obj]'s `status.inventory.entries`, each id written
   * `namespace_name_group_kind`, the namespace empty for a cluster-wide object), each with what
   * [index] holds of it; null when the Kustomization keeps no inventory. It last changed when a
   * condition of its status last did, an apply among them.
   */
  fun flux(obj: JsonObject, keyOf: (group: String, kind: String, namespace: String?, name: String) -> ObjectKey?, index: Index?): Managed? {
    val status = obj["status"] as? JsonObject
    val entries = (status?.get("inventory") as? JsonObject)?.get("entries") as? JsonArray ?: return null
    val since =
      (status["conditions"] as? JsonArray)
        ?.mapNotNull { c -> ((c as? JsonObject)?.get("lastTransitionTime") as? JsonPrimitive)?.contentOrNull?.let { runCatching { Instant.parse(it) }.getOrNull() } }
        ?.maxOrNull()
    val rows =
      entries.mapNotNull { e ->
        val id = ((e as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val parts = id.split('_')
        if (parts.size < 4) return@mapNotNull null
        val kind = parts.last()
        val group = parts[parts.size - 2]
        val namespace = parts.first().ifEmpty { null }
        // A name may hold underscores: what lies between the namespace and the group is the name.
        val name = parts.subList(1, parts.size - 2).joinToString("_")
        row(group, kind, namespace, name, keyOf(group, kind, namespace, name), index, since)
      }
    return Managed(Managed.sorted(rows), txt(R.string.managed_source_lookout))
  }

  /** A row of one object, with the state of a pod, the problem [index] holds of another, or that it is missing where the index holds every object of its kind. */
  private fun row(group: String, kind: String, namespace: String?, name: String, target: ObjectKey?, index: Index?, since: Instant?): ManagedRow {
    val found = index?.byKey?.get(Triple(kind, namespace.orEmpty(), name))
    val problem = found?.problem
    val pod = if (kind == "Pod" && group.isEmpty()) index?.pods?.get(namespace.orEmpty() to name) else null
    return when {
      pod != null -> Managed.pod(pod, target, Instant.now())
      index != null && found == null && index.lists(group, kind, namespace, since) -> ManagedRow(group, kind, namespace, name, RowHealth.FAIL, listOf(txt(R.string.managed_missing)), null, setOf(ManagedFilter.LOOK), target)
      problem != null -> ManagedRow(group, kind, namespace, name, RowHealth.WARN, emptyList(), raw(problem), setOf(ManagedFilter.LOOK), target)
      else -> ManagedRow(group, kind, namespace, name, RowHealth.OK, target = target)
    }
  }

  /** Kinds the cluster deletes by itself, a finished Job after its time to live with its pods: one gone is not missing. */
  private val GONE = setOf("Job", "Pod")

  /** The built-in kinds Search's index lists, by group and kind, pods and ReplicaSets with them: an object of one of these it does not hold is not in the cluster. */
  private val LISTED: Set<Pair<String, String>> = (ResourceTypes.searchable + listOfNotNull(ResourceTypes.forKind("ReplicaSet"))).mapTo(HashSet()) { it.group to it.kind }
}
