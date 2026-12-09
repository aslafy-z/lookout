package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Attention
import java.time.Duration
import java.time.Instant

/** A state of an application the list of apps can be narrowed to. */
enum class ArgoAppState {
  OUT_OF_SYNC,
  DEGRADED,
  ERROR,
  UNKNOWN,

  /** An operation asked, running or terminating, or the health Progressing: something under way. */
  IN_PROGRESS,
}

/**
 * What narrows the list of apps: any of [states] when some are picked, [project] when one is,
 * and [text] in the app's name, namespace or project.
 */
data class ArgoAppFilter(val states: Set<ArgoAppState> = emptySet(), val project: String? = null, val text: String = "") {
  val isEmpty: Boolean
    get() = states.isEmpty() && project == null && text.isBlank()
}

/** How many apps each filter chip stands for, the projects by name. */
data class ArgoAppCounts(val states: Map<ArgoAppState, Int>, val projects: List<Pair<String, Int>>)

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

/** What Lookout works out of Argo CD applications: why one is not healthy or synced, and which to show. */
object Argo {

  fun view(app: ArgoApp): ArgoAppView {
    val results = syncResults(app.status.operationState)
    return ArgoAppView(sources(app), conditions(app), results, results.count(::failed), resourceGroups(resources(app)), history(app))
  }

  /** The sync results as lines to copy: kind, namespace, name, status, hook type, hook phase and message, tab-separated. */
  fun resultsText(results: List<ArgoSyncResource>): String =
    results.joinToString("\n") { r -> listOf(r.kind, r.namespace.orEmpty(), r.name, r.status.orEmpty(), r.hookType.orEmpty(), r.hookPhase.orEmpty(), r.message.orEmpty()).joinToString("\t") }

  /** The managed resources as lines to copy: kind, namespace, name, sync status, health and its message, tab-separated. */
  fun resourcesText(groups: List<ArgoResourceGroup>): String =
    groups.flatMap { it.resources }.joinToString("\n") { r -> listOf(r.kind, r.namespace.orEmpty(), r.name, r.status.orEmpty(), r.health?.status.orEmpty(), r.health?.message.orEmpty()).joinToString("\t") }

  /**
   * Degraded and missing apps first, then the ones out of sync, that Argo CD reports an error
   * on (an app it cannot compare is neither out of sync nor unhealthy) or whose health it
   * cannot tell, then the ones with something under way. While a sync runs, an app out of sync
   * or missing what the sync has not created yet is under way, not in trouble; a sync or a
   * Progressing that lasts past `Attention.PROGRESSING_GRACE` at [now] is trouble, as on Now.
   */
  fun rank(app: ArgoApp, now: Instant = Instant.now()): Int {
    val states = states(app)
    val running = ArgoProgress.runningSince(app)
    val syncing = running != null && Duration.between(running, now) <= Attention.PROGRESSING_GRACE
    val long = (running != null && !syncing) || progressingSince(app)?.let { Duration.between(it, now) > Attention.PROGRESSING_GRACE } == true
    return when {
      app.health == "Degraded" || (app.health == "Missing" && !syncing) -> 0
      (ArgoAppState.OUT_OF_SYNC in states && !syncing) || ArgoAppState.ERROR in states || ArgoAppState.UNKNOWN in states || long -> 1
      ArgoAppState.IN_PROGRESS in states -> 2
      else -> 3
    }
  }

  /** The rank of an app with something under way: [rank] below it is trouble. */
  const val UNDER_WAY = 2

  /**
   * A missing app counts as degraded: both mean it does not run as its source says. An app with
   * an error condition is in error whatever its sync and health say. Unknown is about health: a
   * sync Argo CD cannot tell comes with a ComparisonError, which is an error. An app is in
   * progress while an operation is asked or runs, or while it is Progressing.
   */
  fun states(app: ArgoApp): Set<ArgoAppState> =
    setOfNotNull(
      ArgoAppState.OUT_OF_SYNC.takeIf { app.sync == "OutOfSync" },
      ArgoAppState.DEGRADED.takeIf { app.health == "Degraded" || app.health == "Missing" },
      ArgoAppState.ERROR.takeIf { app.status.conditions.any(::isError) },
      ArgoAppState.UNKNOWN.takeIf { app.health == "Unknown" },
      ArgoAppState.IN_PROGRESS.takeIf { app.health == "Progressing" || app.busy },
    )

  /**
   * Since when [app] is Progressing, null when it is not or does not say. The app's health
   * carries the time it changed (Argo CD 2.14 and later). Without it, only a sync that still
   * runs dates it, by its start: the app waits on what that sync applied. A sync that ended
   * says nothing, since the app may have turned Progressing long after it (a rollout, a pod
   * that moved).
   */
  fun progressingSince(app: ArgoApp): Instant? {
    if (app.health != "Progressing") return null
    val running = app.status.operationState?.takeIf { it.phase == "Running" }
    return instant(app.status.health.lastTransitionTime) ?: instant(running?.startedAt)
  }

  private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** The apps [filter] keeps, the ones that need a look first. */
  fun filter(apps: List<ArgoApp>, filter: ArgoAppFilter): List<ArgoApp> =
    apps
      .filter { app ->
        matches(app, filter.text) &&
          (filter.states.isEmpty() || states(app).any { it in filter.states }) &&
          (filter.project == null || app.spec.project == filter.project)
      }
      .sortedWith(compareBy<ArgoApp> { rank(it) }.thenBy { it.metadata.name }.thenBy { it.metadata.namespace })

  /**
   * The count on each chip, among the apps the text of [filter] keeps: a chip tells what picking
   * it would show. Projects are listed only when the apps span several; the picked one stays
   * listed even at zero, so it can be let go.
   */
  fun counts(apps: List<ArgoApp>, filter: ArgoAppFilter): ArgoAppCounts {
    val typed = apps.filter { matches(it, filter.text) }
    val counted = typed.groupingBy { it.spec.project }.eachCount()
    val projects = (counted.keys + listOfNotNull(filter.project)).sorted().map { it to (counted[it] ?: 0) }
    return ArgoAppCounts(ArgoAppState.entries.associateWith { state -> typed.count { state in states(it) } }, if (apps.map { it.spec.project }.distinct().size > 1) projects else emptyList())
  }

  private fun matches(app: ArgoApp, text: String): Boolean {
    val words = text.trim().lowercase().split(' ').filter { it.isNotEmpty() }
    val hay = "${app.metadata.name} ${app.metadata.namespace} ${app.spec.project}".lowercase()
    return words.all { it in hay }
  }

  /** Every source of [app], each with the revision of the last comparison. */
  fun sources(app: ArgoApp): List<ArgoSourceLine> =
    if (app.spec.sources.isNotEmpty()) app.spec.sources.mapIndexed { i, s -> ArgoSourceLine(s, app.status.sync.revisions.getOrNull(i)) }
    else listOfNotNull(app.spec.source?.let { ArgoSourceLine(it, app.status.sync.revision) })

  /** The sources a history entry deployed, each with its revision. */
  fun sources(entry: ArgoHistory): List<ArgoSourceLine> =
    if (entry.sources.isNotEmpty()) entry.sources.mapIndexed { i, s -> ArgoSourceLine(s, entry.revisions.getOrNull(i)) }
    else listOfNotNull(entry.source?.let { ArgoSourceLine(it, entry.revision) })

  /**
   * A revision short enough for a row: a commit is cut to 7 characters and so is the digest of
   * an OCI source (`sha256:` then 64 characters), a tag or a chart version stays whole.
   */
  fun short(revision: String): String = HASH.matchEntire(revision)?.let { it.groupValues[1] + it.groupValues[2].take(7) } ?: revision

  /**
   * The page of a Git source for a browser: its repository, or the commit [revision] where the
   * host is one whose address of a commit is known. Null for a Helm chart, an OCI source, and
   * an address that is neither http(s) nor the ssh form of a Git address.
   */
  fun web(source: ArgoSource, revision: String? = null): String? {
    if (source.chart != null) return null
    val address = source.repoURL.trim()
    val (host, path) =
      (SCP.matchEntire(address) ?: WEB.matchEntire(address))?.let { it.groupValues[1].lowercase() to it.groupValues[2].trim('/').removeSuffix(".git") } ?: return null
    if (path.isEmpty()) return null
    val repository = "https://$host/$path"
    val commit = revision?.takeIf { COMMIT.matches(it) } ?: return repository
    return when (host) {
      "github.com", "codeberg.org" -> "$repository/commit/$commit"
      "gitlab.com" -> "$repository/-/commit/$commit"
      else -> repository
    }
  }

  /** `git@host:path`, the form ssh takes without a scheme. */
  private val SCP = Regex("""[\w.-]+@([\w.-]+):(?!/)(.+)""")

  /** `https://host/path`, `http://` or `ssh://`, with whatever user and port stand before the path. */
  private val WEB = Regex("""(?:https?|ssh)://(?:[^@/]+@)?([\w.-]+)(?::\d+)?/(.+)""")
  private val COMMIT = Regex("[0-9a-f]{40}")

  /** A Git commit, or a digest with its algorithm in front. */
  private val HASH = Regex("([a-z0-9]+:)?([0-9a-f]{40,})")

  /** Whether [condition] is an error (ComparisonError, SyncError, InvalidSpecError...): the others are warnings. */
  fun isError(condition: ArgoCondition): Boolean = condition.type.endsWith("Error")

  /** The app's conditions, errors first. */
  fun conditions(app: ArgoApp): List<ArgoCondition> = app.status.conditions.sortedBy { if (isError(it)) 0 else 1 }

  /** Whether the sync could not apply [result], or its hook did not end well. */
  fun failed(result: ArgoSyncResource): Boolean = result.status == "SyncFailed" || result.hookPhase == "Failed" || result.hookPhase == "Error"

  /**
   * What the last sync did to each object, the failed ones first, in the order Argo CD gave
   * otherwise. A cluster-wide object comes with an empty namespace, read as none.
   */
  fun syncResults(operation: ArgoOperation?): List<ArgoSyncResource> =
    operation?.syncResult?.resources.orEmpty().map { if (it.namespace == "") it.copy(namespace = null) else it }.sortedBy { if (failed(it)) 0 else 1 }

  /**
   * The resources of [app], each with a health. Argo CD 3 keeps the health of resources out of
   * the Application (`status.resourceHealthSource` is `appTree`) and names the ones behind an
   * app that is not healthy in its health message: "Caused by apps/Deployment:shop/web,
   * ceph.rook.io/CephCluster:rook-ceph/rook-ceph". Those take the health of the app, which is
   * the worst of theirs; a resource that carries its own health keeps it.
   */
  fun resources(app: ArgoApp): List<ArgoResource> {
    val causes = causes(app.status.health.message).ifEmpty { return app.status.resources }
    val health = ArgoHealth(status = app.health)
    return app.status.resources.map { r -> if (r.health?.status == null && Cause(r.group, r.kind, r.namespace.orEmpty(), r.name) in causes) r.copy(health = health) else r }
  }

  private data class Cause(val group: String, val kind: String, val namespace: String, val name: String)

  private const val CAUSED_BY = "Caused by "

  /** The resources a health message names, each written `group/Kind:namespace/name`. */
  private fun causes(message: String?): Set<Cause> {
    if (message == null || !message.startsWith(CAUSED_BY)) return emptySet()
    return message
      .removePrefix(CAUSED_BY)
      .split(", ")
      .mapNotNull { entry ->
        val type = entry.substringBefore(':', "").ifEmpty { return@mapNotNull null }
        val target = entry.substringAfter(':')
        Cause(type.substringBeforeLast('/', ""), type.substringAfterLast('/'), target.substringBeforeLast('/', ""), target.substringAfterLast('/'))
      }
      .toSet()
  }

  /** Whether [resource] needs a look, the most pressing first: out of sync, missing, degraded, progressing, then [FINE]. */
  fun rank(resource: ArgoResource): Int =
    when {
      resource.status == "OutOfSync" -> 0
      resource.health?.status == "Missing" -> 1
      resource.health?.status == "Degraded" -> 2
      resource.health?.status in setOf("Progressing", "Suspended") -> 3
      else -> FINE
    }

  /** The [rank] of a resource that is synced and healthy, or whose health is not told. */
  const val FINE = 4

  /** The managed resources by kind: kinds holding one that needs a look first, by the worst [rank], and those first within a kind. */
  fun resourceGroups(resources: List<ArgoResource>): List<ArgoResourceGroup> =
    resources
      .groupBy { it.group to it.kind }
      .map { (key, rows) -> ArgoResourceGroup(key.first, key.second, rows.sortedWith(compareBy<ArgoResource> { rank(it) }.thenBy { it.namespace.orEmpty() }.thenBy { it.name }), rows.count { rank(it) < FINE }) }
      .sortedWith(compareBy<ArgoResourceGroup> { g -> g.resources.minOf { rank(it) } }.thenBy { it.kind }.thenBy { it.group })

  /** The history, the latest sync first. */
  fun history(app: ArgoApp): List<ArgoHistory> = app.status.history.sortedByDescending { it.id }
}
