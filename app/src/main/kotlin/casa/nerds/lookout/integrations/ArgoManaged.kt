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
   * health message. A hook the last sync ran, which is no resource of the app, gets its own row.
   */
  fun of(app: ArgoApp, view: ArgoAppView): Managed {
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
    return Managed(Managed.sorted(rows + hooks), txt(R.string.managed_source_argo))
  }

  private fun key(kind: String, namespace: String?, name: String, group: String) = ObjectKey(kind, namespace?.ifEmpty { null }, name, group.ifEmpty { null })
}
