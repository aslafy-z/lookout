package casa.nerds.lookout.integrations

/** One source of an app with the revision the live state was last compared with, when known. */
data class ArgoSourceLine(val source: ArgoSource, val revision: String?)

/** The managed resources of one kind, the troubled first; [troubled] counts those. */
data class ArgoResourceGroup(val group: String, val kind: String, val resources: List<ArgoResource>, val troubled: Int)

/**
 * An app's page, worked out once per read: its sources, its conditions with errors first, what
 * the last sync did to each object with the [failed] ones first, its resources by kind and its
 * history, the latest sync first.
 */
data class ArgoAppView(
  val sources: List<ArgoSourceLine>,
  val conditions: List<ArgoCondition>,
  val results: List<ArgoSyncResource>,
  val failed: Int,
  val groups: List<ArgoResourceGroup>,
  val history: List<ArgoHistory>,
)

/** What Lookout works out of Argo CD applications: why one is not healthy or synced. */
object Argo {

  fun view(app: ArgoApp): ArgoAppView {
    val results = syncResults(app.status.operationState)
    return ArgoAppView(sources(app), conditions(app), results, results.count(::failed), resourceGroups(app.status.resources), history(app))
  }

  /** The sync results as lines to copy: kind, namespace, name, status, hook type, hook phase and message, tab-separated. */
  fun resultsText(results: List<ArgoSyncResource>): String =
    results.joinToString("\n") { r -> listOf(r.kind, r.namespace.orEmpty(), r.name, r.status.orEmpty(), r.hookType.orEmpty(), r.hookPhase.orEmpty(), r.message.orEmpty()).joinToString("\t") }

  /** The managed resources as lines to copy: kind, namespace, name, sync status, health and its message, tab-separated. */
  fun resourcesText(groups: List<ArgoResourceGroup>): String =
    groups.flatMap { it.resources }.joinToString("\n") { r -> listOf(r.kind, r.namespace.orEmpty(), r.name, r.status.orEmpty(), r.health?.status.orEmpty(), r.health?.message.orEmpty()).joinToString("\t") }

  /** Every source of [app], each with the revision of the last comparison. */
  fun sources(app: ArgoApp): List<ArgoSourceLine> =
    if (app.spec.sources.isNotEmpty()) app.spec.sources.mapIndexed { i, s -> ArgoSourceLine(s, app.status.sync.revisions.getOrNull(i)) }
    else listOfNotNull(app.spec.source?.let { ArgoSourceLine(it, app.status.sync.revision) })

  /** The sources a history entry deployed, each with its revision. */
  fun sources(entry: ArgoHistory): List<ArgoSourceLine> =
    if (entry.sources.isNotEmpty()) entry.sources.mapIndexed { i, s -> ArgoSourceLine(s, entry.revisions.getOrNull(i)) }
    else listOfNotNull(entry.source?.let { ArgoSourceLine(it, entry.revision) })

  /** A revision short enough for a row: a commit is cut to 7 characters, a tag or a chart version stays whole. */
  fun short(revision: String): String = if (revision.length >= 40 && revision.all { it in "0123456789abcdef" }) revision.take(7) else revision

  /** Whether [condition] is an error (ComparisonError, SyncError, InvalidSpecError...): the others are warnings. */
  fun isError(condition: ArgoCondition): Boolean = condition.type.endsWith("Error")

  /** The app's conditions, errors first. */
  fun conditions(app: ArgoApp): List<ArgoCondition> = app.status.conditions.sortedBy { if (isError(it)) 0 else 1 }

  /** Whether the sync could not apply [result], or its hook did not end well. */
  fun failed(result: ArgoSyncResource): Boolean = result.status == "SyncFailed" || result.hookPhase == "Failed" || result.hookPhase == "Error"

  /** What the last sync did to each object, the failed ones first, in the order Argo CD gave otherwise. */
  fun syncResults(operation: ArgoOperation?): List<ArgoSyncResource> = operation?.syncResult?.resources.orEmpty().sortedBy { if (failed(it)) 0 else 1 }

  /** Whether [resource] needs a look: 0 when its health is bad, 1 when it only differs from its source, 2 when all is well. */
  fun rank(resource: ArgoResource): Int =
    when {
      resource.health?.status in setOf("Degraded", "Missing") -> 0
      resource.status == "OutOfSync" || resource.health?.status in setOf("Progressing", "Suspended") -> 1
      else -> 2
    }

  /** The managed resources by kind: kinds holding a degraded or out-of-sync one first, and those first within a kind. */
  fun resourceGroups(resources: List<ArgoResource>): List<ArgoResourceGroup> =
    resources
      .groupBy { it.group to it.kind }
      .map { (key, rows) -> ArgoResourceGroup(key.first, key.second, rows.sortedWith(compareBy<ArgoResource> { rank(it) }.thenBy { it.namespace.orEmpty() }.thenBy { it.name }), rows.count { rank(it) < 2 }) }
      .sortedWith(compareBy<ArgoResourceGroup> { g -> g.resources.minOf { rank(it) } }.thenBy { it.kind }.thenBy { it.group })

  /** The history, the latest sync first. */
  fun history(app: ArgoApp): List<ArgoHistory> = app.status.history.sortedByDescending { it.id }
}
