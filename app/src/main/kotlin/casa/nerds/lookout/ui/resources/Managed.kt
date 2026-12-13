package casa.nerds.lookout.ui.resources

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Argo
import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoAppView
import casa.nerds.lookout.integrations.HelmObject
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** How a managed resource reads at a glance: the glyph of its row. [NONE] is a row its source tells no health of. */
enum class RowHealth {
  FAIL,
  WARN,
  PENDING,
  OK,
  NONE,
}

/** What a filter of the Resources tab keeps. [ALL] keeps every row but the orphans, which are not the owner's. */
enum class ManagedFilter {
  ALL,
  LOOK,
  OUT_OF_SYNC,
  SYNC_FAILED,
  ORPHANED,
}

/**
 * One resource an owner manages, as one row of its Resources tab: what it is, the glyph of its
 * state, the words of what is not as expected ([states], empty when all is well), the one
 * message that says why, the filters it falls under, and the page a tap opens.
 */
data class ManagedRow(
  val group: String,
  val kind: String,
  val namespace: String?,
  val name: String,
  val health: RowHealth,
  val states: List<Txt> = emptyList(),
  val message: Txt? = null,
  val tags: Set<ManagedFilter> = emptySet(),
  val target: ObjectKey? = null,
)

/**
 * The managed resources of one owner, worst first. [source] names where the states come from
 * ("Argo CD", "Flux inventory", "Helm manifest", "ownerReferences"); [reportedOrphans] is how many
 * orphans the owner itself reports, when it does (Argo CD's OrphanedResourceWarning).
 */
data class Managed(val rows: List<ManagedRow>, val source: Txt, val reportedOrphans: Int? = null) {
  val owned: List<ManagedRow> = rows.filter { ManagedFilter.ORPHANED !in it.tags }

  /** How many rows each filter keeps. */
  val counts: Map<ManagedFilter, Int> =
    ManagedFilter.entries.associateWith { f -> if (f == ManagedFilter.ALL) owned.size else rows.count { f in it.tags } }

  fun shown(filter: ManagedFilter): List<ManagedRow> = if (filter == ManagedFilter.ALL) owned else rows.filter { filter in it.tags }

  /** The filters worth a chip: All, and those that keep a row. */
  val filters: List<ManagedFilter> = ManagedFilter.entries.filter { it == ManagedFilter.ALL || (counts[it] ?: 0) > 0 }

  val look: Int
    get() = counts[ManagedFilter.LOOK] ?: 0
}

object ManagedRows {

  private val ORDER = compareBy<ManagedRow> { it.health.ordinal }.thenBy { it.kind }.thenBy { it.namespace.orEmpty() }.thenBy { it.name }

  private fun sorted(rows: List<ManagedRow>): List<ManagedRow> {
    val (orphans, owned) = rows.partition { ManagedFilter.ORPHANED in it.tags }
    return owned.sortedWith(ORDER) + orphans.sortedWith(ORDER)
  }

  private fun key(kind: String, namespace: String?, name: String, group: String): ObjectKey = ObjectKey(kind, namespace?.ifEmpty { null }, name, group.ifEmpty { null })

  /**
   * The resources of an Argo CD app with what Argo CD knows of each: its sync status and health
   * from `status.resources`, and what the last sync did to it, merged on one row. A hook the last
   * sync ran and that is no resource of the app gets its own row. [orphans] are the objects of the
   * app's namespace no app manages, from Lookout's own index.
   */
  fun argo(app: ArgoApp, view: ArgoAppView, orphans: List<IndexedObject> = emptyList()): Managed {
    val results = view.results.associateBy { listOf(it.group, it.kind, it.namespace.orEmpty(), it.name) }
    val resources = Argo.resources(app)
    val seen = HashSet<List<String>>()
    val rows =
      resources.map { r ->
        val id = listOf(r.group, r.kind, r.namespace.orEmpty(), r.name)
        seen += id
        val result = results[id]
        val failed = result != null && Argo.failed(result)
        val health = r.health?.status
        val outOfSync = r.status == "OutOfSync"
        val glyph =
          when {
            failed || health == "Degraded" || health == "Missing" -> RowHealth.FAIL
            outOfSync -> RowHealth.WARN
            health == "Progressing" || health == "Suspended" -> RowHealth.PENDING
            health == null -> RowHealth.NONE
            else -> RowHealth.OK
          }
        val states =
          listOfNotNull(
            r.status?.takeIf { it != "Synced" }?.let(::raw),
            health?.takeIf { it != "Healthy" }?.let(::raw),
            txt(R.string.managed_prune).takeIf { r.requiresPruning },
            txt(R.string.managed_sync_failed).takeIf { failed },
          )
        val message = (if (failed) result?.message else r.health?.message)?.takeIf { it.isNotBlank() }?.let(::raw)
        val tags =
          setOfNotNull(
            ManagedFilter.LOOK.takeIf { glyph == RowHealth.FAIL || glyph == RowHealth.WARN },
            ManagedFilter.OUT_OF_SYNC.takeIf { outOfSync },
            ManagedFilter.SYNC_FAILED.takeIf { failed },
          )
        ManagedRow(r.group, r.kind, r.namespace, r.name, glyph, states, message, tags, key(r.kind, r.namespace, r.name, r.group))
      }
    val hooks =
      view.results
        .filter { listOf(it.group, it.kind, it.namespace.orEmpty(), it.name) !in seen }
        .map { h ->
          val failed = Argo.failed(h)
          val words = listOfNotNull(h.hookType?.takeIf { it.isNotEmpty() }?.let { txt(R.string.argo_hook, it) }, (h.hookPhase ?: h.status)?.let(::raw))
          ManagedRow(
            h.group,
            h.kind,
            h.namespace,
            h.name,
            if (failed) RowHealth.FAIL else RowHealth.OK,
            if (failed) words else emptyList(),
            h.message?.takeIf { failed && it.isNotBlank() }?.let(::raw),
            setOfNotNull(ManagedFilter.LOOK.takeIf { failed }, ManagedFilter.SYNC_FAILED.takeIf { failed }),
            key(h.kind, h.namespace, h.name, h.group),
          )
        }
    val orphanRows = orphans.map { o -> ManagedRow(o.group.orEmpty(), o.kind, o.namespace, o.name, RowHealth.NONE, listOf(txt(R.string.managed_orphaned)), null, setOf(ManagedFilter.ORPHANED), ObjectKey(o.kind, o.namespace, o.name, o.group)) }
    val reported = view.conditions.firstOrNull { it.type == "OrphanedResourceWarning" }?.message?.let { Regex("(\\d+) orphaned").find(it)?.groupValues?.get(1)?.toIntOrNull() }
    return Managed(sorted(rows + hooks + orphanRows), txt(R.string.managed_source_argo), reported)
  }

  /**
   * The objects of [namespaces] no app manages and nothing owns, as Argo CD counts orphans: top-level
   * objects of the [index] that are no resource of any of [apps]. Pods, events, endpoints and what
   * the API server makes by itself (a namespace's root CA ConfigMap, its default ServiceAccount) are
   * left out.
   */
  fun orphans(namespaces: Set<String>, apps: List<ArgoApp>, index: List<IndexedObject>): List<IndexedObject> {
    if (namespaces.isEmpty()) return emptyList()
    val managed = apps.flatMapTo(HashSet()) { a -> a.status.resources.map { Triple(it.kind, it.namespace.orEmpty(), it.name) } }
    return index.filter { o ->
      o.namespace in namespaces && o.owners.isEmpty() && o.kind !in NOT_ORPHANS && !(o.kind == "ConfigMap" && o.name == "kube-root-ca.crt") && !(o.kind == "ServiceAccount" && o.name == "default") && Triple(o.kind, o.namespace.orEmpty(), o.name) !in managed
    }
  }

  private val NOT_ORPHANS = setOf("Pod", "Event", "Endpoints", "EndpointSlice", "ReplicaSet", "Job", "ControllerRevision", "Lease")

  /** A row of what Lookout's [index] knows of an object: a problem it found, or nothing to say. [missing] marks one the index should hold and does not. */
  private fun hydrated(group: String, kind: String, namespace: String?, name: String, target: ObjectKey?, index: Map<Triple<String, String, String>, IndexedObject>?, extra: Set<ManagedFilter> = emptySet()): ManagedRow {
    val found = index?.get(Triple(kind, namespace.orEmpty(), name))
    val problem = found?.problem
    return when {
      index != null && found == null && kind in INDEXED_KINDS -> ManagedRow(group, kind, namespace, name, RowHealth.FAIL, listOf(raw("Missing")), null, setOf(ManagedFilter.LOOK) + extra, target)
      problem != null -> ManagedRow(group, kind, namespace, name, if (kind == "Pod") RowHealth.FAIL else RowHealth.WARN, emptyList(), raw(problem), setOf(ManagedFilter.LOOK) + extra, target)
      else -> ManagedRow(group, kind, namespace, name, if (kind in HEALTHY_KINDS && found != null) RowHealth.OK else RowHealth.NONE, emptyList(), null, extra, target)
    }
  }

  /** Kinds Lookout's index holds whatever the cluster: a manifest entry of one of these missing from it is missing from the cluster. */
  private val INDEXED_KINDS = setOf("Deployment", "StatefulSet", "DaemonSet", "Service", "ConfigMap", "Secret", "ServiceAccount", "PersistentVolumeClaim", "CronJob", "Ingress")

  /** Kinds whose health Lookout reads from their pods: no problem then reads as healthy. */
  private val HEALTHY_KINDS = setOf("Deployment", "StatefulSet", "DaemonSet", "Pod", "ReplicaSet", "CronJob", "Job")

  private fun byKey(index: List<IndexedObject>?) = index?.associateBy { Triple(it.kind, it.namespace.orEmpty(), it.name) }

  /** The objects a Helm release's manifest names, each with what Lookout's index knows of it. */
  fun helm(objects: List<HelmObject>, keyOf: (HelmObject) -> ObjectKey?, index: List<IndexedObject>?): Managed {
    val known = byKey(index)
    val rows = objects.map { o -> val k = keyOf(o); hydrated(o.group, o.kind, k?.namespace ?: o.namespace, o.name, k, known) }
    return Managed(sorted(rows), txt(R.string.managed_source_helm))
  }

  /**
   * The inventory of a Flux Kustomization (`status.inventory.entries`, ids written
   * `namespace_name_group_kind`), each with what Lookout's index knows of it.
   */
  fun flux(obj: JsonObject, index: List<IndexedObject>?): Managed? {
    val entries = ((obj["status"] as? JsonObject)?.get("inventory") as? JsonObject)?.get("entries") as? JsonArray ?: return null
    val known = byKey(index)
    val rows =
      entries.mapNotNull { e ->
        val id = ((e as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        val parts = id.split('_')
        if (parts.size < 4) return@mapNotNull null
        val kind = parts.last()
        val group = parts[parts.size - 2]
        val namespace = parts.first().ifEmpty { null }
        val name = parts.subList(1, parts.size - 2).joinToString("_")
        hydrated(group, kind, namespace, name, key(kind, namespace, name, group), known)
      }
    return Managed(sorted(rows), txt(R.string.managed_source_flux))
  }

  /** What the object of [uid] owns through ownerReferences, at any depth, from Lookout's [index]: a Deployment's ReplicaSets and pods, an operator's objects. */
  fun owned(uid: String, index: List<IndexedObject>): Managed? {
    if (uid.isEmpty()) return null
    val children = HashMap<String, MutableList<IndexedObject>>()
    index.forEach { o -> o.owners.forEach { children.getOrPut(it) { mutableListOf() } += o } }
    val found = ArrayList<IndexedObject>()
    val seen = HashSet<String>()
    val next = ArrayDeque(listOf(uid))
    while (next.isNotEmpty()) children[next.removeFirst()]?.forEach { c -> if (c.uid.isNotEmpty() && seen.add(c.uid)) { found += c; next += c.uid } }
    if (found.isEmpty()) return null
    val known = byKey(index)
    val rows = found.map { o -> hydrated(o.group.orEmpty(), o.kind, o.namespace, o.name, ObjectKey(o.kind, o.namespace, o.name, o.group), known) }
    return Managed(sorted(rows), txt(R.string.managed_source_owners))
  }
}
