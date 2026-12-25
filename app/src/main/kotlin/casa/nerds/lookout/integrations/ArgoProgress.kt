package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Attention
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A refresh asked from Lookout at [at], [hard] or not, with what the app said just before it:
 * when it was last compared ([reconciledAt]), its sync state, the revision it was compared with,
 * and when its last operation started ([operationAt]).
 */
data class ArgoRefreshAsk(val at: Instant, val hard: Boolean, val reconciledAt: String?, val sync: String, val revision: String?, val operationAt: String? = null)

/** Where a refresh asked from Lookout stands. */
sealed interface ArgoRefreshState {
  /** Argo CD has not compared the app yet. */
  data object Waiting : ArgoRefreshState

  /**
   * Done: the app is [sync] at [revision]; [changed] when either differs from before the ask.
   * [error] is the type of the error Argo CD reports on the app (a ComparisonError when it could
   * not render its source), whose message the page shows.
   */
  data class Done(val sync: String, val revision: String?, val changed: Boolean, val error: String? = null) : ArgoRefreshState

  /** Not done after [ArgoProgress.REFRESH_WAIT]: the request is still on the app. */
  data object Late : ArgoRefreshState
}

/**
 * The stages of an operation, as Argo CD's phases and two more: asked, not taken by the controller
 * yet; and running, but stopped until a person approves what it deletes.
 */
enum class ArgoOpStage {
  ASKED,
  RUNNING,
  APPROVAL,
  TERMINATING,
  SUCCEEDED,
  FAILED,
  ERROR;

  val running: Boolean
    get() = this == ASKED || this == RUNNING || this == APPROVAL || this == TERMINATING
}

/** What a sync still has to do to one object, or did not manage to. */
enum class ArgoTaskState {
  FAILED,
  RUNNING,
  WAITING,
}

/** One object of a sync that is not done: [hook] is its hook type, [wave] its sync wave. */
data class ArgoTask(val group: String, val kind: String, val namespace: String?, val name: String, val hook: String?, val state: ArgoTaskState, val message: String?, val wave: Long)

/**
 * The last operation of an app, worked out for its progress: its [stage], whether auto-sync
 * started it, what Argo CD says of it, when it started and ended, how many of the [total]
 * objects it covers are [synced] (applied, pruned, or a hook that succeeded), the [step] of the
 * hooks that run (PreSync, PostSync) and the [wave] it is at when the app's objects span several,
 * the objects that failed, run or wait ([tasks], in that order), the [revisions] it synced to and
 * the [approval] it waits for.
 */
data class ArgoSyncProgress(
  val stage: ArgoOpStage,
  val automated: Boolean,
  val message: String?,
  val startedAt: Instant?,
  val finishedAt: Instant?,
  val synced: Int,
  val total: Int,
  val step: String?,
  val wave: Long?,
  val tasks: List<ArgoTask>,
  val revisions: List<String>,
  val approval: ArgoApproval.Prune? = null,
)

/**
 * What an app's page follows: the [refresh] asked from it, the start of the operation it saw run
 * ([followed]), whether that one was asked from the page ([askedHere]), and since when the page
 * sees the app Healthy after it ([healthySince], the phone's clock).
 */
data class ArgoFollow(val refresh: ArgoRefreshAsk? = null, val followed: Instant? = null, val askedHere: Boolean = false, val healthySince: Instant? = null)

/**
 * What the top of an app's page tells: its operation ([sync]), else the refresh asked from it,
 * [refresh] where it stands. [health] is the one a sync that succeeded left the app in, null
 * until Argo CD has said it; [settling] while the page still waits for it to be said or to settle.
 */
data class ArgoTold(val sync: ArgoSyncProgress?, val refresh: ArgoRefreshState?, val ask: ArgoRefreshAsk?, val askedHere: Boolean, val health: String? = null, val settling: Boolean = false)

/** How far a refresh or a sync of an Argo CD app has come. */
object ArgoProgress {

  /** Set on an app to ask for a refresh; the controller removes it once it has compared the app. */
  const val REFRESH = "argocd.argoproj.io/refresh"

  /** A refresh not done within this is told as late: the controller is busy, down, or cannot reach the source. */
  val REFRESH_WAIT: Duration = Duration.ofMinutes(2)

  /**
   * After a refresh found an app with auto-sync OutOfSync, how long its page waits for the sync
   * Argo CD starts right after: the controller starts it on its next pass, within seconds.
   */
  val AUTO_SYNC_WAIT: Duration = Duration.ofSeconds(20)

  /** How long an app's page waits, once a sync succeeded, for the comparison Argo CD makes right after, which says how the sync left the app. */
  val COMPARE_WAIT: Duration = Duration.ofSeconds(30)

  /** An app Healthy for this long after a sync was left Healthy by it: what breaks it later is not the sync's. */
  val HEALTHY_WAIT: Duration = Duration.ofMinutes(2)

  /** A refresh of [app], asked at [now]. */
  fun ask(app: ArgoApp, hard: Boolean, now: Instant): ArgoRefreshAsk = ArgoRefreshAsk(now, hard, app.status.reconciledAt, app.sync, revision(app), app.status.operationState?.startedAt)

  /**
   * Where [ask] stands on [app], as read after it at [now]. Done once the request has left the
   * app, as `argocd app get --refresh` waits for, or once the app was compared after the last
   * comparison before the ask: the two are written apart. Comparing [ArgoStatus.reconciledAt]
   * with the one before the ask, not with the phone's clock, keeps a skew between the two
   * clocks out of it.
   */
  fun refresh(app: ArgoApp, ask: ArgoRefreshAsk, now: Instant): ArgoRefreshState {
    val reconciled = instant(app.status.reconciledAt)
    val before = instant(ask.reconciledAt)
    val compared = reconciled != null && (before == null || reconciled.isAfter(before))
    if (REFRESH !in app.metadata.annotations || compared) {
      val revision = revision(app)
      return ArgoRefreshState.Done(app.sync, revision, app.sync != ask.sync || revision != ask.revision, app.status.conditions.firstOrNull(Argo::isError)?.type)
    }
    return if (Duration.between(ask.at, now) >= REFRESH_WAIT) ArgoRefreshState.Late else ArgoRefreshState.Waiting
  }

  /**
   * Whether [app] is on its way as a list sees it ([followed]), has a refresh [ask] not done
   * yet, or one done at [doneAt] (the phone's clock; [now] when not noted) that found the app
   * OutOfSync with auto-sync on, for [AUTO_SYNC_WAIT] while no operation started since the ask,
   * or a sync that the page saw succeed at [syncedAt] (the phone's clock too) and whose
   * [healthAfter] is not said yet, for [COMPARE_WAIT]: what a page watches it for.
   */
  fun inFlight(app: ArgoApp, ask: ArgoRefreshAsk?, now: Instant, doneAt: Instant? = null, syncedAt: Instant? = null): Boolean {
    if (followed(app, now)) return true
    if (syncedAt != null && healthAfter(app) == null && Duration.between(syncedAt, now) < COMPARE_WAIT) return true
    if (ask == null) return false
    return when (val r = refresh(app, ask, now)) {
      ArgoRefreshState.Waiting -> true
      ArgoRefreshState.Late -> false
      is ArgoRefreshState.Done -> r.sync == "OutOfSync" && app.autoSync && app.status.operationState?.startedAt == ask.operationAt && Duration.between(doneAt ?: now, now) < AUTO_SYNC_WAIT
    }
  }

  /**
   * What the top of the page of [app] tells at [now], given what it [follow]s: the operation
   * while it is asked or runs, and once it ended when the page saw it run; else the refresh
   * asked from the page. Null when there is neither. [following] is whether the page still
   * watches the app.
   */
  fun told(app: ArgoApp, follow: ArgoFollow, now: Instant, following: Boolean = false): ArgoTold? {
    val sync = sync(app)?.takeIf { it.stage.running || (it.startedAt != null && it.startedAt == follow.followed) }
    val refresh = follow.refresh?.let { refresh(app, it, now) }
    if (sync == null && refresh == null) return null
    val succeeded = sync?.stage == ArgoOpStage.SUCCEEDED
    val health = if (!succeeded) null else if (leftHealthy(follow, now)) HEALTHY else healthAfter(app)
    return ArgoTold(sync, refresh, follow.refresh, follow.askedHere && sync != null, health, settling = succeeded && following && (health == null || health == PROGRESSING))
  }

  /** [follow] with what [app], as read or watched at [now], says of the health the operation it follows left it in. */
  fun noted(app: ArgoApp, follow: ArgoFollow, now: Instant): ArgoFollow {
    if (follow.followed == null || leftHealthy(follow, now) || !succeeded(app, follow.followed)) return follow
    val health = healthAfter(app) ?: return follow
    return follow.copy(healthySince = if (health == HEALTHY) follow.healthySince ?: now else null)
  }

  private fun leftHealthy(follow: ArgoFollow, now: Instant): Boolean = follow.healthySince?.let { Duration.between(it, now) >= HEALTHY_WAIT } == true

  /** Whether the last operation of [app] is the one that began at [start], and it succeeded. */
  fun succeeded(app: ArgoApp, start: Instant): Boolean = app.status.operationState?.let { it.phase == "Succeeded" && instant(it.startedAt) == start } == true

  /**
   * The health the last operation of [app] left it in, null until it is known. An operation
   * succeeds once its objects are applied, before they work, and the health on the app stays the
   * one of before until Argo CD compares it again. Progressing needs no such wait: it is what the
   * objects just applied do.
   */
  fun healthAfter(app: ArgoApp): String? {
    val ended = instant(app.status.operationState?.finishedAt)
    val compared = instant(app.status.reconciledAt)
    return app.health.takeIf { it == PROGRESSING || ended == null || (compared != null && !compared.isBefore(ended)) }
  }

  /** The revision the app was last compared with, the revisions of its sources joined when it has several. */
  fun revision(app: ArgoApp): String? = app.status.sync.revisions.takeIf { it.isNotEmpty() }?.joinToString(" ") ?: app.status.sync.revision

  /**
   * The operation of [app], null when it has none. An operation asked but not taken yet leaves
   * the state of the previous one on the app: that one is not told as this one's.
   */
  fun sync(app: ArgoApp): ArgoSyncProgress? {
    val op = app.status.operationState
    val stage = stage(op?.phase)
    val asked = app.operation
    if (asked != null && (op == null || stage?.running != true)) {
      val automated = ((asked["initiatedBy"] as? JsonObject)?.get("automated") as? JsonPrimitive)?.content == "true"
      return ArgoSyncProgress(ArgoOpStage.ASKED, automated, null, null, null, 0, 0, null, null, emptyList(), emptyList())
    }
    if (op == null || stage == null) return null
    val results = Argo.syncResults(op)
    val hooks = results.filter { !it.hookType.isNullOrEmpty() }
    val applied = results.filter { it.hookType.isNullOrEmpty() }
    val live = app.status.resources.filter { !it.hook }
    val waves = live.associate { key(it.group, it.kind, it.namespace, it.name) to (it.syncWave ?: 0L) }
    val ask = op.operation?.sync
    val targets = ask?.resources.orEmpty()
    // What the sync covers: the objects it was limited to, the ones out of sync when it applies only
    // those, or every object of the app; an object to prune counts once the sync has pruned it.
    val scope =
      when {
        targets.isNotEmpty() -> targets.map { key(it.group, it.kind, it.namespace, it.name) }
        ask?.syncOptions.orEmpty().any { it == OUT_OF_SYNC_ONLY } -> live.filter { it.status == "OutOfSync" && !it.requiresPruning }.map { key(it.group, it.kind, it.namespace, it.name) }
        else -> live.filter { !it.requiresPruning }.map { key(it.group, it.kind, it.namespace, it.name) }
      }.toSet() + applied.map { key(it.group, it.kind, it.namespace, it.name) }
    val done = applied.filter { it.status in APPLIED }.map { key(it.group, it.kind, it.namespace, it.name) }.toSet()
    val failed = results.filter(Argo::failed)
    val running = hooks.filter { it.hookPhase == "Running" || it.hookPhase == "Pending" || it.hookPhase.isNullOrEmpty() }
    val resultKeys = applied.map { key(it.group, it.kind, it.namespace, it.name) }.toSet()
    val waiting = (scope - resultKeys).sortedWith(compareBy<Key> { waves[it] ?: 0L }.thenBy { it.kind }.thenBy { it.name })
    val tasks =
      failed.map { ArgoTask(it.group, it.kind, it.namespace, it.name, it.hookType?.ifEmpty { null }, ArgoTaskState.FAILED, it.message?.ifBlank { null }, waves[key(it.group, it.kind, it.namespace, it.name)] ?: 0L) } +
        running.filterNot(Argo::failed).map { ArgoTask(it.group, it.kind, it.namespace, it.name, it.hookType, ArgoTaskState.RUNNING, it.message?.ifBlank { null }, 0L) } +
        waiting.map { ArgoTask(it.group, it.kind, it.namespace.ifEmpty { null }, it.name, null, ArgoTaskState.WAITING, null, waves[it] ?: 0L) }
    // The hooks that run say the step; within the Sync step, the wave is the furthest one applied.
    val step = running.firstOrNull()?.syncPhase?.takeIf { it.isNotEmpty() && it != SYNC }
    val spans = scope.mapNotNull { waves[it] }.toSet().size > 1
    val wave =
      if (!stage.running || !spans || step != null) null
      else applied.filter { (it.syncPhase ?: SYNC) == SYNC }.mapNotNull { waves[key(it.group, it.kind, it.namespace, it.name)] }.maxOrNull() ?: scope.mapNotNull { waves[it] }.minOrNull()
    val result = op.syncResult
    val approval = ArgoApprovals.asked(app) as? ArgoApproval.Prune
    return ArgoSyncProgress(
      stage = if (approval != null) ArgoOpStage.APPROVAL else stage,
      automated = op.operation?.initiatedBy?.automated == true,
      // One approved is still there until the controller takes it.
      message = op.message?.trim()?.ifEmpty { null }?.takeUnless(ArgoApprovals::waits),
      startedAt = instant(op.startedAt),
      finishedAt = instant(op.finishedAt),
      synced = (done intersect scope).size + hooks.count { it.hookPhase == "Succeeded" },
      total = scope.size + hooks.size,
      step = step,
      wave = wave,
      tasks = tasks,
      revisions = result?.revisions?.takeIf { it.isNotEmpty() } ?: listOfNotNull(result?.revision),
      approval = approval,
    )
  }

  /**
   * Since when the operation of [app] runs, when it runs: an app whose sync has run past
   * `Attention.PROGRESSING_GRACE` waits on something that does not come (a hook that hangs, a
   * resource that never turns healthy).
   */
  fun runningSince(app: ArgoApp): Instant? = app.status.operationState?.takeIf { it.phase == "Running" }?.let { instant(it.startedAt) }

  /**
   * Whether a list of apps, or the page of [app], keeps it current with a watch of its own at [now]: while an
   * operation is asked or runs, and while the app is Progressing, up to
   * `Attention.PROGRESSING_GRACE` from when it says it started; past it, the app is an item of
   * Now that each read of the list keeps current.
   */
  fun followed(app: ArgoApp, now: Instant): Boolean {
    if (app.busy) return true
    if (app.health != PROGRESSING) return false
    val since = Argo.progressingSince(app) ?: return true
    return Duration.between(since, now) <= Attention.PROGRESSING_GRACE
  }

  /** A span of an operation, to the second under an hour: "42 s", "3 min 05 s", "1 h 12 min". */
  fun elapsed(d: Duration): String {
    val s = d.seconds.coerceAtLeast(0)
    return when {
      s < 60 -> "$s s"
      s < 3600 -> "${s / 60} min %02d s".format(s % 60)
      else -> "${s / 3600} h ${(s % 3600) / 60} min"
    }
  }

  private fun stage(phase: String?): ArgoOpStage? =
    when (phase) {
      "Running" -> ArgoOpStage.RUNNING
      "Terminating" -> ArgoOpStage.TERMINATING
      "Succeeded" -> ArgoOpStage.SUCCEEDED
      "Failed" -> ArgoOpStage.FAILED
      "Error" -> ArgoOpStage.ERROR
      else -> null
    }

  private data class Key(val group: String, val kind: String, val namespace: String, val name: String)

  /** An object as both lists name it: a cluster-wide one has no namespace in one and an empty one in the other. */
  private fun key(group: String, kind: String, namespace: String?, name: String) = Key(group, kind, namespace.orEmpty(), name)

  private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** What a sync result says of an object it applied or pruned. */
  private val APPLIED = setOf("Synced", "Pruned", "PruneSkipped")

  private const val OUT_OF_SYNC_ONLY = "ApplyOutOfSyncOnly=true"

  private const val SYNC = "Sync"

  private const val PROGRESSING = "Progressing"

  private const val HEALTHY = "Healthy"
}
