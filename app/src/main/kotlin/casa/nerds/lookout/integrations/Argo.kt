package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.page.Causes
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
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

/** What came in since the sync [before]: the page of its forge that shows it. */
data class ArgoCompared(val before: Long, val url: String)

/**
 * An app's page, worked out once per read: its sources, what the last sync did to each object
 * with the [failed] ones first, and its history, the latest sync first. Its resources are the rows of its Resources tab ([ArgoManaged]).
 */
data class ArgoAppView(
  val sources: List<ArgoSourceLine>,
  val results: List<ArgoSyncResource>,
  val failed: Int,
  val history: List<ArgoHistory>,
)

/** What Lookout works out of Argo CD applications: why one is not healthy or synced, and which to show. */
object Argo {
  const val GROUP = "argoproj.io"

  fun view(app: ArgoApp): ArgoAppView {
    val results = syncResults(app.status.operationState)
    return ArgoAppView(sources(app), results, results.count(::failed), history(app))
  }

  /** The message of the last operation to copy, only when it failed: "successfully synced" is nothing to paste. */
  fun operationCopy(operation: ArgoOperation): String? = operation.message?.takeIf { operation.phase in FAILED && it.isNotBlank() }

  /** What the last operation says beside its phase: "successfully synced (all tasks run)" is that phase again. */
  fun operationSaid(operation: ArgoOperation): String? = operation.message?.takeIf { it.isNotBlank() && !(operation.phase == "Succeeded" && it.startsWith("successfully synced")) }

  private val FAILED = setOf("Failed", "Error")

  /**
   * Degraded and missing apps first, then the ones out of sync, that Argo CD reports an error
   * on (an app it cannot compare is neither out of sync nor unhealthy) or whose health it
   * cannot tell, then the ones with something under way. While a sync runs, an app out of sync
   * or missing what the sync has not created yet is under way, not in trouble; a sync or a
   * Progressing that lasts past `Attention.PROGRESSING_GRACE` at [now] is trouble, as on Now, and
   * so is what waits for an approval.
   */
  fun rank(app: ArgoApp, now: Instant = Instant.now()): Int {
    val states = states(app)
    val running = ArgoProgress.runningSince(app)
    val syncing = running != null && Duration.between(running, now) <= Attention.PROGRESSING_GRACE
    val long = (running != null && !syncing) || ArgoApprovals.asked(app) != null || progressingSince(app)?.let { Duration.between(it, now) > Attention.PROGRESSING_GRACE } == true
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
   * The glyph of an app's page from its [rank]: degraded, missing or with an error condition
   * is broken (the error's notice is red too), the rest of trouble a look, what is under way a ring.
   */
  fun pageHealth(app: ArgoApp, now: Instant = Instant.now()): PageHealth? =
    when (rank(app, now)) {
      0 -> PageHealth.FAIL
      1 -> if (ArgoAppState.ERROR in states(app)) PageHealth.FAIL else PageHealth.WARN
      UNDER_WAY -> PageHealth.PENDING
      else -> null
    }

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

  /** How long a person has kept an app from syncing on its own: from [since], or from before it ([least]). */
  data class SyncOff(val since: Instant, val least: Boolean)

  /**
   * Since when a person has kept [app] from syncing on its own, as Lookout wrote it down, else at
   * least since the last change of who did: a sync asked for later moves the time of the managed
   * fields. Null when nobody has, or when they do not tell.
   */
  fun autoSyncOff(app: ArgoApp): SyncOff? {
    val who = app.metadata.autoSyncOffBy
    val changed = instant(who.at)?.takeIf { app.autoSyncOff } ?: return null
    val written = if (who.by == ArgoSyncOff.LOOKOUT) instant(app.metadata.annotations[ArgoWrites.AUTO_SYNC_OFF_AT]) else null
    return SyncOff(written ?: changed, least = written == null)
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
    return revision?.let { commit(source.repoURL, it) } ?: forge(source.repoURL)?.let { (host, path) -> "https://$host/$path" }
  }

  /** The page of the [commit] of the Git repository at [address]; null for what is no commit, or on a host whose address of one is not known. */
  fun commit(address: String, commit: String): String? {
    if (!COMMIT.matches(commit)) return null
    val (host, path) = forge(address) ?: return null
    // One's own GitLab, Gitea or Forgejo most often says what it is in its name.
    val between =
      when {
        host == CODEBERG || GITHUB_LIKE.any(host::startsWith) -> "commit"
        host.startsWith(GITLAB) -> "-/commit"
        host == "bitbucket.org" -> "commits"
        else -> return null
      }
    return "https://$host/$path/$between/$commit"
  }

  /**
   * The page of what came in with [line], a source as the sync [entry] of [history] deployed it,
   * since the sync before it that deployed that source. Null without such a sync, for a revision
   * one of them deployed already (deployed again, or gone back to), and where the host has no
   * address of a comparison that is known.
   */
  fun compared(history: List<ArgoHistory>, entry: ArgoHistory, line: ArgoSourceLine): ArgoCompared? {
    fun what(s: ArgoSource) = listOf(s.repoURL, s.path, s.chart, s.ref)
    val earlier =
      history.filter { it.id < entry.id }.sortedByDescending { it.id }.flatMap { h -> sources(h).filter { what(it.source) == what(line.source) }.mapNotNull { s -> s.revision?.let { h.id to it } } }
    val (before, from) = earlier.firstOrNull() ?: return null
    val to = line.revision?.takeIf { r -> earlier.none { it.second == r } } ?: return null
    return compare(line.source.repoURL, from, to)?.let { ArgoCompared(before, it) }
  }

  /** The page that compares two commits of the Git repository at [address]; null as [commit]'s. */
  fun compare(address: String, from: String, to: String): String? {
    if (!COMMIT.matches(from) || !COMMIT.matches(to)) return null
    val (host, path) = forge(address) ?: return null
    val between = if (host == CODEBERG || GITHUB_LIKE.any(host::startsWith)) "compare" else if (host.startsWith(GITLAB)) "-/compare" else return null
    return "https://$host/$path/$between/$from...$to"
  }

  /** The host of the Git repository at [address] and its path there; null for an address no browser opens. */
  private fun forge(address: String): Pair<String, String>? =
    address.trim().let { SCP.matchEntire(it) ?: WEB.matchEntire(it) }?.let { it.groupValues[1].lowercase() to it.groupValues[2].trim('/').removeSuffix(".git") }?.takeIf { it.second.isNotEmpty() }

  private const val CODEBERG = "codeberg.org"
  private const val GITLAB = "gitlab."
  private val GITHUB_LIKE = listOf("github.", "gitea.", "forgejo.")

  /** `git@host:path`, the form ssh takes without a scheme. */
  private val SCP = Regex("""[\w.-]+@([\w.-]+):(?!/)(.+)""")

  /** `https://host/path`, `http://` or `ssh://`, with whatever user and port stand before the path. */
  private val WEB = Regex("""(?:https?|ssh)://(?:[^@/]+@)?([\w.-]+)(?::\d+)?/(.+)""")
  internal val COMMIT = Regex("[0-9a-f]{40}")

  /** A Git commit, or a digest with its algorithm in front. */
  private val HASH = Regex("([a-z0-9]+:)?([0-9a-f]{40,})")

  /** Whether [condition] is an error (ComparisonError, SyncError, InvalidSpecError...): the others are warnings. */
  fun isError(condition: ArgoCondition): Boolean = condition.type.endsWith("Error")

  /** The app's conditions, errors first. */
  fun conditions(app: ArgoApp): List<ArgoCondition> = app.status.conditions.sortedBy { if (isError(it)) 0 else 1 }

  /** Whether the sync could not apply [result], or its hook did not end well. */
  fun failed(result: ArgoSyncResource): Boolean = result.status == "SyncFailed" || result.hookPhase == "Failed" || result.hookPhase == "Error"

  /**
   * Whether the sync made or changed what [result] is of, by the word `kubectl apply` ends its line
   * with, after the line of `kubectl auth reconcile` for a role or a binding. A server-side apply
   * and a replace say the same of every object, so they tell nothing; a dry run changes nothing.
   */
  fun changed(result: ArgoSyncResource): Boolean = result.status == "Synced" && result.message?.let(CHANGED::containsMatchIn) == true

  private val CHANGED = Regex("(^|\\. )\\S+/\\S+ (created|configured)\\b(?! \\((server )?dry run\\))")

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

  /**
   * Why [app] is not well, in a line, when Argo CD reports no error on it: the objects that broke
   * a degraded or missing app, else why the last sync of one out of sync failed. Null when Argo CD
   * says neither.
   */
  fun why(app: ArgoApp): Txt? {
    val broken = app.health == "Degraded" || app.health == "Missing"
    return (if (broken) behind(app) else null) ?: if (broken || app.sync == "OutOfSync") app.status.operationState?.let(::failure) else null
  }

  /** The objects whose health is that of [app], by kind and name: those its health message names, else those that carry it. */
  private fun behind(app: ArgoApp): Txt? =
    named(causes(app.status.health.message).map { it.kind to it.name }.ifEmpty { app.status.resources.filter { it.health?.status == app.health }.map { it.kind to it.name } })

  /** What a failed [operation] says: of the objects it failed on when it names some, else of itself. */
  private fun failure(operation: ArgoOperation): Txt? {
    val message = operationCopy(operation) ?: return null
    val results = syncResults(operation).filter(::failed).sortedBy { it.message.isNullOrBlank() }
    val said = results.firstOrNull()?.message?.ifBlank { null }
    // The API server names the object it refused again, before what is wrong with it.
    val cause = raw(Causes.of(ArgoConditions.cause(said?.substringAfter(REFUSED) ?: message)))
    return txt(R.string.now_argo_sync_failed, listOfNotNull(named(results.map { it.kind to it.name }), cause).joined(": "))
  }

  private const val REFUSED = " is invalid: "

  /** The first of [objects], each a kind and a name, and how many more there are. */
  private fun named(objects: List<Pair<String, String>>): Txt? {
    val first = objects.firstOrNull()?.let { (kind, name) -> raw("$kind $name") } ?: return null
    return if (objects.size == 1) first else txt(R.string.now_argo_objects, first, objects.size - 1)
  }

  /**
   * The namespace [app] deploys to when it deploys to the cluster that holds it (`in-cluster`);
   * null for another cluster, whose objects Lookout does not read here, or for no namespace.
   */
  fun localNamespace(app: ArgoApp): String? = app.spec.destination?.namespace?.ifEmpty { null }?.takeIf { deploysHere(app) }

  /** Whether [app] deploys to the cluster that holds it (`in-cluster`), or names no destination Lookout read. */
  fun deploysHere(app: ArgoApp): Boolean {
    val to = app.spec.destination ?: return true
    return isHere(to.server, to.name)
  }

  /** Whether a destination of this [server] and [name] is the cluster that holds the app; one without either counts as such. */
  fun isHere(server: String?, name: String?): Boolean = server == IN_CLUSTER_SERVER || name == IN_CLUSTER || (server == null && name == null)

  private const val IN_CLUSTER = "in-cluster"
  private const val IN_CLUSTER_SERVER = "https://kubernetes.default.svc"

  /**
   * The repository digest in a container's [imageID] (`repo@sha256:…`); null for the bare ID
   * of an image built on the node (`sha256:…`), which no registry serves.
   */
  fun digest(imageID: String): String? = imageID.substringAfterLast('@', "").takeIf { DIGEST.matches(it) }

  private val DIGEST = Regex("[a-z0-9]+(?:[.+_-][a-z0-9]+)*:[0-9a-fA-F]{32,}")

  /** The history, the latest sync first. */
  fun history(app: ArgoApp): List<ArgoHistory> = app.status.history.sortedByDescending { it.id }
}
