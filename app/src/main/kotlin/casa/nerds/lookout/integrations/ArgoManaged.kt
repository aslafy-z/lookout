package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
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
   * health message. Only resources Argo CD manages are rows of the list: a result the sync
   * pruned is gone. Each hook the last sync ran, or that Argo CD lists, gets one row under Hooks,
   * out of the list and its count, as Argo CD keeps them out of its own.
   */
  fun of(app: ArgoApp, view: ArgoAppView): Managed {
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
    return Managed(Managed.sorted(rows + hooks), txt(R.string.managed_source_argo))
  }

  /** Argo CD's hook types in the order a sync runs them. */
  private val HOOK_ORDER = listOf("PreSync", "Sync", "Skip", "PostSync", "SyncFail", "PreDelete", "PostDelete")

  private fun key(kind: String, namespace: String?, name: String, group: String) = ObjectKey(kind, namespace?.ifEmpty { null }, name, group.ifEmpty { null })
}
