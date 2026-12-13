package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.ManagedRow
import casa.nerds.lookout.kube.RowHealth
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/** The resources of an Argo CD app as the rows of its Resources tab. */
object ArgoManaged {

  /**
   * One row per resource of [app], with what Argo CD knows of it merged: its sync status and
   * health from `status.resources` ([Argo.resources], so Argo CD 3's app tree health counts), and
   * what the last sync did to it ([view]'s results). A failed sync's own words say why over the
   * health message. A hook the last sync ran, which is no resource of the app, gets its own row.
   * [orphans] get a row each under the Orphaned filter, beside the count Argo CD
   * gives of them.
   */
  fun of(app: ArgoApp, view: ArgoAppView, orphans: List<IndexedObject> = emptyList()): Managed {
    val results = view.results.associateBy { listOf(it.group, it.kind, it.namespace.orEmpty(), it.name) }
    val seen = HashSet<List<String>>()
    val rows =
      Argo.resources(app).map { r ->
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
            else -> RowHealth.OK
          }
        ManagedRow(
          group = r.group,
          kind = r.kind,
          namespace = r.namespace?.ifEmpty { null },
          name = r.name,
          health = glyph,
          states =
            listOfNotNull(
              r.status?.takeIf { it != "Synced" }?.let(::raw),
              health?.takeIf { it != "Healthy" }?.let(::raw),
              txt(R.string.managed_prune).takeIf { r.requiresPruning },
              txt(R.string.managed_sync_failed).takeIf { failed },
            ),
          message = (if (failed) result?.message else r.health?.message)?.takeIf { it.isNotBlank() }?.let(::raw),
          tags =
            setOfNotNull(
              ManagedFilter.LOOK.takeIf { glyph == RowHealth.FAIL || glyph == RowHealth.WARN },
              ManagedFilter.OUT_OF_SYNC.takeIf { outOfSync },
              ManagedFilter.SYNC_FAILED.takeIf { failed },
            ),
          target = key(r.kind, r.namespace, r.name, r.group),
        )
      }
    val hooks =
      view.results
        .filter { listOf(it.group, it.kind, it.namespace.orEmpty(), it.name) !in seen }
        .map { h ->
          val failed = Argo.failed(h)
          ManagedRow(
            group = h.group,
            kind = h.kind,
            namespace = h.namespace,
            name = h.name,
            health = if (failed) RowHealth.FAIL else RowHealth.OK,
            // A hook is told as one: its type and how its run ended.
            states = listOfNotNull(h.hookType?.takeIf { it.isNotEmpty() }?.let { txt(R.string.argo_hook, it) }, (h.hookPhase ?: h.status)?.let(::raw)),
            message = h.message?.takeIf { failed && it.isNotBlank() }?.let(::raw),
            tags = if (failed) setOf(ManagedFilter.LOOK, ManagedFilter.SYNC_FAILED) else emptySet(),
            target = key(h.kind, h.namespace, h.name, h.group),
          )
        }
    val orphaned =
      orphans.map { o ->
        ManagedRow(o.group.orEmpty(), o.kind, o.namespace, o.name, RowHealth.OK, listOf(txt(R.string.managed_orphaned)), tags = setOf(ManagedFilter.ORPHANED), target = ObjectKey(o.kind, o.namespace, o.name, o.group))
      }
    return Managed(Managed.sorted(rows + hooks + orphaned), txt(R.string.managed_source_argo), reportedOrphans(app))
  }

  /** Whether Argo CD warns that [app]'s namespace holds objects no app manages: its project asks it to. */
  fun warnsOfOrphans(app: ArgoApp): Boolean = app.status.conditions.any { it.type == ArgoConditions.ORPHANED }

  /** How many orphans Argo CD counts for [app], from its warning ("Application has 8 orphaned resources"). */
  fun reportedOrphans(app: ArgoApp): Int? =
    app.status.conditions.firstOrNull { it.type == ArgoConditions.ORPHANED }?.message?.let { COUNT.find(it)?.groupValues?.get(1)?.toIntOrNull() }

  /**
   * The orphans of [app] as Argo CD finds them, from Lookout's [index]: the top-level objects of
   * its destination namespace (when it deploys to this cluster) that no app of [apps] names as a
   * resource and that the project's [ignore] list does not match. What nobody writes by hand is
   * left out: pods and the objects a controller makes (owned ones, events, endpoints, leases),
   * the namespace's root CA ConfigMap and its default ServiceAccount.
   */
  fun orphans(app: ArgoApp, apps: List<ArgoApp>, index: List<IndexedObject>, ignore: List<OrphanIgnore>): List<IndexedObject> {
    val namespace = Argo.localNamespace(app) ?: return emptyList()
    val managed = (apps + app).flatMapTo(HashSet()) { a -> a.status.resources.map { Triple(it.kind, it.namespace.orEmpty(), it.name) } }
    return index.filter { o ->
      o.namespace == namespace &&
        o.owners.isEmpty() &&
        o.kind !in NOT_ORPHANS &&
        !(o.kind == "ConfigMap" && o.name == "kube-root-ca.crt") &&
        !(o.kind == "ServiceAccount" && o.name == "default") &&
        Triple(o.kind, namespace, o.name) !in managed &&
        ignore.none { it.matches(o.group.orEmpty(), o.kind, o.name) }
    }
  }

  private val COUNT = Regex("(\\d+) orphaned")
  private val NOT_ORPHANS = setOf("Pod", "Event", "Endpoints", "EndpointSlice", "ReplicaSet", "Job", "ControllerRevision", "Lease")

  private fun key(kind: String, namespace: String?, name: String, group: String) = ObjectKey(kind, namespace?.ifEmpty { null }, name, group.ifEmpty { null })
}
