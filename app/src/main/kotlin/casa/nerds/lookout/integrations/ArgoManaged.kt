package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.Managed
import casa.nerds.lookout.kube.ManagedFilter
import casa.nerds.lookout.kube.ManagedRow
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.RowHealth
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt

/** The orphans Lookout found for an app ([objects]), and whether its project's ignore list could be read for them. */
data class ArgoOrphans(val objects: List<IndexedObject>, val ignoresRead: Boolean)

/** The resources of an Argo CD app as the rows of its Resources tab. */
object ArgoManaged {

  /**
   * One row per resource of [app], with what Argo CD knows of it merged: its sync status and
   * health from `status.resources` ([Argo.resources], so Argo CD 3's app tree health counts), and
   * what the last sync did to it ([view]'s results). A failed sync's own words say why over the
   * health message. Only resources Argo CD manages are rows of the list: a result the sync
   * pruned is gone. Each hook the last sync ran, or that Argo CD lists, gets one row under Hooks,
   * out of the list and its count, as Argo CD keeps them out of its own. [orphans] get a row each
   * under the Orphaned filter, but for one that is already a row (a hook left in place), beside
   * the count Argo CD gives of them and why the two may differ.
   */
  fun of(app: ArgoApp, view: ArgoAppView, orphans: ArgoOrphans? = null): Managed {
    val results = view.results.filter { it.hookType.isNullOrEmpty() }.associateBy { listOf(it.group, it.kind, it.namespace.orEmpty(), it.name) }
    val seen = HashSet<List<String>>()
    val rows =
      Argo.resources(app).filter { !it.hook }.map { r ->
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
          message = (if (failed) result.message else r.health?.message)?.takeIf { it.isNotBlank() }?.let(::raw),
          tags =
            setOfNotNull(
              ManagedFilter.LOOK.takeIf { glyph == RowHealth.FAIL || glyph == RowHealth.WARN },
              ManagedFilter.OUT_OF_SYNC.takeIf { outOfSync },
              ManagedFilter.SYNC_FAILED.takeIf { failed },
              ManagedFilter.CHANGED.takeIf { result != null && Argo.changed(result) },
            ),
          target = key(r.kind, r.namespace, r.name, r.group),
        )
      }
    // A hook runs once per phase it names (PreSync,PostSync): one row for all its runs, told by the worst.
    val runs = view.results.filter { !it.hookType.isNullOrEmpty() }.groupBy { listOf(it.group, it.kind, it.namespace.orEmpty(), it.name) }
    val listed = app.status.resources.filter { it.hook }.associateBy { listOf(it.group, it.kind, it.namespace.orEmpty(), it.name) }
    val hooks =
      (runs.keys + listed.keys).filter { it !in seen }.map { id ->
        val all = runs[id].orEmpty()
        val run = all.firstOrNull(Argo::failed) ?: all.firstOrNull { it.hookPhase != "Succeeded" } ?: all.firstOrNull()
        val failed = run != null && Argo.failed(run)
        val types = all.mapNotNull { it.hookType }.distinct().sortedBy { HOOK_ORDER.indexOf(it).takeIf { i -> i >= 0 } ?: HOOK_ORDER.size }
        val (group, kind, namespace, name) = id
        ManagedRow(
          group = group,
          kind = kind,
          namespace = namespace.ifEmpty { null },
          name = name,
          health = if (failed) RowHealth.FAIL else RowHealth.OK,
          // A hook is told as one: its types and how its run ended.
          states = listOfNotNull(types.takeIf { it.isNotEmpty() }?.let { txt(R.string.argo_hook, it.joinToString(", ")) }, (run?.hookPhase ?: run?.status ?: listed[id]?.health?.status)?.let(::raw)),
          message = run?.message?.takeIf { failed && it.isNotBlank() }?.let(::raw),
          tags = if (failed) setOf(ManagedFilter.HOOKS, ManagedFilter.SYNC_FAILED) else setOf(ManagedFilter.HOOKS),
          target = key(kind, namespace, name, group),
        )
      }
    val taken = (rows + hooks).mapTo(HashSet()) { it.id }
    val orphaned =
      orphans?.objects.orEmpty().map { o -> ManagedRow(groupOf(o), o.kind, o.namespace, o.name, RowHealth.OK, listOf(txt(R.string.managed_orphaned)), tags = setOf(ManagedFilter.ORPHANED), target = ObjectKey(o.kind, o.namespace, o.name, o.group)) }.filter { it.id !in taken }
    val reported = reportedOrphans(app)
    // Which way the counts differ says what may cause it.
    val gap =
      reported?.takeIf { orphans != null && it != orphaned.size }?.let { n ->
        val why =
          when {
            orphaned.size < n -> R.plurals.managed_orphans_fewer
            !orphans!!.ignoresRead -> R.plurals.managed_orphans_unread
            else -> R.plurals.managed_orphans_more
          }
        plural(why, n, n)
      }
    return Managed(Managed.sorted(rows + hooks + orphaned), txt(R.string.managed_source_argo), reported, gap)
  }

  /** Argo CD's hook types in the order a sync runs them. */
  private val HOOK_ORDER = listOf("PreSync", "Sync", "Skip", "PostSync", "SyncFail", "PreDelete", "PostDelete")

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
   * the namespace's root CA ConfigMap, its default ServiceAccount and the `kubernetes` Service of
   * `default`. Only apps that deploy to this cluster manage something here, each object by its
   * group too.
   */
  fun orphans(app: ArgoApp, apps: List<ArgoApp>, index: List<IndexedObject>, ignore: List<OrphanIgnore>): List<IndexedObject> {
    val namespace = Argo.localNamespace(app) ?: return emptyList()
    val managed = (apps + app).filter(Argo::deploysHere).flatMapTo(HashSet()) { a -> a.status.resources.map { listOf(it.group, it.kind, it.namespace.orEmpty(), it.name) } }
    return index.filter { o ->
      val group = groupOf(o)
      o.namespace == namespace &&
        o.owners.isEmpty() &&
        o.kind !in NOT_ORPHANS &&
        !(o.kind == "ConfigMap" && o.name == "kube-root-ca.crt") &&
        !(o.kind == "ServiceAccount" && o.name == "default") &&
        !(namespace == "default" && o.kind == "Service" && o.name == "kubernetes") &&
        listOf(group, o.kind, namespace, o.name) !in managed &&
        ignore.none { it.matches(group, o.kind, o.name) }
    }
  }

  /** The kinds an orphan may be, as Lookout reads them in one namespace: what [orphans] does not leave out. */
  val orphanKinds: List<ResourceType>
    get() =
      (ResourceTypes.searchable + listOf("ServiceAccount", "ResourceQuota", "LimitRange").mapNotNull(ResourceTypes::forKind) + ResourceTypes.integrationSearchable).filter { it.namespaced && it.kind !in NOT_ORPHANS }.distinct()

  /** The API group of [o]: Search's index leaves it out for a kind Lookout knows. */
  private fun groupOf(o: IndexedObject): String = o.group ?: ResourceTypes.forKind(o.kind)?.group.orEmpty()

  private val COUNT = Regex("(\\d+) orphaned")
  private val NOT_ORPHANS = setOf("Pod", "Event", "Endpoints", "EndpointSlice", "ReplicaSet", "Job", "ControllerRevision", "Lease")

  private fun key(kind: String, namespace: String?, name: String, group: String) = ObjectKey(kind, namespace?.ifEmpty { null }, name, group.ifEmpty { null })
}
