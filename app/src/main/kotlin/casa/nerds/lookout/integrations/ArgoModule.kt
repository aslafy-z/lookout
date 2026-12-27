package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ListPoll
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.followObject
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Change
import casa.nerds.lookout.kube.FormCustom
import casa.nerds.lookout.kube.Kept
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleEvent
import casa.nerds.lookout.kube.ModuleTile
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Named
import casa.nerds.lookout.kube.Naming
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.navigation.ArgoAppsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObject

/** What Now reads of Argo CD: its [apps], and as JSON the ApplicationSets ([sets]) that make some of them, null when this read of them failed. */
data class ArgoLists(val apps: List<ArgoApp>, val sets: List<JsonObject>? = emptyList())

/** The Argo CD Applications and ApplicationSets that need a person, the apps under way, what they synced lately and the workloads they manage. */
object ArgoModule : IntegrationModule<ArgoLists> {
  private const val APP = "Application"

  /** The troubles of an app under way, apart from those of one that has been so for long. */
  private const val SYNCING = "syncing"
  private const val PROGRESSING = "progressing-now"

  /** The one of an ApplicationSet that syncs its apps by steps. */
  private const val STEPS = "steps"

  override val kind = IntegrationKind.ARGO_CD

  override val known = Known.each(Argo.GROUP, listOf("v1alpha1"), APP, ArgoSets.KIND, ArgoProjects.KIND)

  override val searched =
    listOf(
      ResourceType("Application", Argo.GROUP, "v1alpha1", "applications", namespaced = true),
      ResourceType("ApplicationSet", Argo.GROUP, "v1alpha1", "applicationsets", namespaced = true),
    )

  override val lists = setOf(Listed(Argo.GROUP, "applications"), Listed(Argo.GROUP, ArgoSets.PLURAL))

  override val watched = mapOf(Argo.GROUP to setOf(APP, ArgoSets.KIND))

  /** Its screen shows the same read. */
  override val pace = ReadPace.PODS

  /** An app is read whole, with the state of every resource it manages. */
  override fun every(read: ArgoLists): Long = ListPoll.of(read.apps.size, ListPoll.APPS)

  override fun unread(read: ArgoLists): Int = Kept.unread(read.apps)

  override val reasonClass = "gitops"

  override val placed = false

  override fun named(kind: String): Txt = if (kind == APP) txt(R.string.now_argo_app) else raw(kind)

  /** The ApplicationSets are read on their own: credentials that may not list them, or a read of them that fails, still get the apps. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): ArgoLists = coroutineScope {
    val sets = async {
      try {
        kept(IntegrationReads.Kinds(), kube, versionOf, Argo.GROUP, ArgoSets.KIND, ArgoSets.PLURAL)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
    }
    val version = versionOf(Argo.GROUP, APP)
    val apps = if (version == null) emptyList() else kube.access.list(Listed(Argo.GROUP, "applications")) { Integrations.argoApps(kube, version, it) }
    ArgoLists(apps, sets.await())
  }

  /** Each app under way (a sync asked or running, an app Progressing) follows a watch of its own ([argoLive]): a sync shows as it goes, at the cost of one watch per such app. */
  override fun live(read: Flow<Loaded<ArgoLists>>, objects: LiveObjects, stale: () -> Unit): Flow<Loaded<ArgoLists>> {
    val apps = argoLive(read.map { l -> l.mapped { it.apps } }, { watched(it, objects) }, { ArgoProgress.followed(it, Instant.now()) }, stale, System::currentTimeMillis)
    return combine(apps, read.map { l -> l.value.let { if (it == null) emptyList<JsonObject>() else it.sets } }.distinctUntilChanged()) { l, sets -> l.mapped { ArgoLists(it, sets) } }
  }

  /** The same read, its value put through [change]. */
  private fun <A, B> Loaded<A>.mapped(change: (A) -> B): Loaded<B> = Loaded(value?.let(change), fetchedAt, error, refreshing, live, held)

  /** The app [app] as its watch tells it ([followObject]), while it is under way; a null when it is gone or cannot be watched. */
  private fun watched(app: ArgoApp, objects: LiveObjects): Flow<ArgoApp?> = flow {
    val version = objects.versionOf(Argo.GROUP, APP) ?: return@flow emit(null)
    val type = ResourceType(APP, Argo.GROUP, version, "applications", true)
    val decode = { obj: JsonObject -> runCatching { KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), obj) }.getOrNull() }
    emitAll(followObject({ objects.watch(type, app.metadata.namespace, app.metadata.name) }, decode, { ArgoProgress.followed(it, Instant.now()) }))
  }

  /**
   * The Argo CD applications that need a person, the degraded and missing first, then by name:
   * the ones that do not run as their source says, the ones out of sync, and the ones Argo CD
   * reports an error on, which may be neither (an app it cannot compare keeps its last health).
   * So are the ones whose health Argo CD cannot tell, past [Attention.NEW_APP_GRACE] of their creation
   * when they date it, and the ones Progressing for over [Attention.PROGRESSING_GRACE]; an app that does
   * not say since when it is Progressing is not listed for it. So are the ones whose sync has run
   * for over [Attention.PROGRESSING_GRACE], whatever their health: the sync waits on something that does
   * not come (a hook that hangs, a resource that never turns healthy). While a sync runs within
   * that time, an app out of sync or missing what the sync has not created yet is as expected:
   * [underWay] tells it. One that waits for an approval ([ArgoApprovals]) is listed at once. An
   * ApplicationSet with an error comes before the apps of its severity, as those it makes no longer
   * follow it. While they cannot be read, those that [before], the last read, listed stay.
   */
  override fun problems(read: ArgoLists, now: Instant, before: List<AttentionItem.OfModule>): List<AttentionItem.OfModule> {
    val sets = read.sets?.let { all -> Attention.troubled(all, ArgoSets::trouble).map { (namespace, name, t) -> set(name, namespace, t.message) } } ?: before.filter { it.kind == ArgoSets.KIND }
    return (sets + bySteps(troubled(read.apps, now), read, now)).sortedBy { it.severity }
  }

  override fun problems(read: ArgoLists, now: Instant): List<AttentionItem.OfModule> = problems(read, now, emptyList())

  /** An ApplicationSet Argo CD reports an error on, as [message] says. */
  internal fun set(name: String, namespace: String, message: Txt) =
    AttentionItem.OfModule(kind, ArgoSets.KIND, Argo.GROUP, namespace, name, message, failing = false, trouble = Reason.GENERATOR)

  /**
   * [items] without the apps that are only out of sync because their ApplicationSet has not come
   * to their step ([ArgoSteps]), as long as one they wait for is itself listed, which then says how
   * many wait for it, or was synced within [Attention.PROGRESSING_GRACE]: the steps go on.
   */
  private fun bySteps(items: List<AttentionItem.OfModule>, read: ArgoLists, now: Instant): List<AttentionItem.OfModule> {
    val held = HashMap<Subject, List<Subject>>()
    val moving = HashSet<Subject>()
    for (set in read.sets.orEmpty()) {
      val steps = ArgoSteps.of(set) ?: continue
      val namespace = Attention.named(set).first
      steps.held().forEach { (app, by) -> held[Subject(APP, namespace, app)] = by.map { Subject(APP, namespace, it.name) } }
      steps.moving.filter { recent(it.since, now) }.mapTo(moving) { Subject(APP, namespace, it.name) }
    }
    if (held.isEmpty()) return items
    val listed = items.mapTo(HashSet()) { it.subject() }
    val behind = read.apps.filter { Argo.states(it) == setOf(ArgoAppState.OUT_OF_SYNC) }.mapTo(HashSet()) { Subject(APP, it.metadata.namespace, it.metadata.name) }
    val quiet = held.filter { (app, by) -> app in listed && app in behind && by.any { it in listed || it in moving } }.keys
    return items
      .filter { it.subject() !in quiet }
      .map { item ->
        val waits = held.filter { (app, by) -> item.subject() in by && (app in quiet || app !in listed) }.keys
        item.copy(holds = waits.size, standsFor = waits.filter { it in quiet })
      }
  }

  private fun AttentionItem.OfModule.subject() = Subject(kind, namespace, name)

  private fun recent(since: Instant?, now: Instant): Boolean = since != null && Duration.between(since, now) <= Attention.PROGRESSING_GRACE

  private fun troubled(apps: List<ArgoApp>, now: Instant): List<AttentionItem.OfModule> =
    apps
      .mapNotNull { app ->
        val states = Argo.states(app)
        val created = app.metadata.creationTimestamp?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val unknown = ArgoAppState.UNKNOWN in states && (created == null || Duration.between(created, now) > Attention.NEW_APP_GRACE)
        val stuck = Argo.progressingSince(app)?.takeIf { Duration.between(it, now) > Attention.PROGRESSING_GRACE }
        val running = ArgoProgress.runningSince(app)
        val approval = ArgoApprovals.asked(app)
        val syncing = running?.takeIf { approval != null || Duration.between(it, now) > Attention.PROGRESSING_GRACE }
        val underWay = running != null && syncing == null
        val degraded = app.health == "Degraded" || (app.health == "Missing" && !underWay)
        val outOfSync = ArgoAppState.OUT_OF_SYNC in states && !underWay
        val held = Argo.autoSyncOff(app)
        val left = held != null && Duration.between(held.since, now) > Attention.LEFT_OFF_GRACE
        if (!degraded && !outOfSync && ArgoAppState.ERROR !in states && !unknown && stuck == null && syncing == null && approval == null && !left) return@mapNotNull null
        val error = app.status.conditions.firstOrNull(Argo::isError)
        item(app.metadata.name, app.metadata.namespace, app.sync, app.health, error?.type, error?.message?.trim()?.ifEmpty { null }, stuck?.toString(), syncing?.toString(), Argo.why(app) ?: held?.let { txt(if (it.least) R.string.now_argo_auto_sync_off_least else R.string.now_argo_auto_sync_off, ObjectFacts.age(Duration.between(it.since, now))) }, approval)
      }
      .sortedWith(compareBy({ it.severity }, { it.name }, { it.namespace }))

  /**
   * An app that is degraded, missing or out of sync, whose health Argo CD cannot tell, or that it
   * reports an error on: [condition] is the type of its first error condition (ComparisonError,
   * SyncError, InvalidSpecError...) and [message] what that one says. [progressingSince] is set
   * for an app Progressing for long, [syncingSince] for one whose sync has run for long. [why] is
   * told of an app without such a condition ([Argo.why]), or that its auto-sync was left off, the
   * only thing to say of one that is well. What the app waits for an [approval] of is told before
   * either: nothing goes on without it.
   */
  internal fun item(name: String, namespace: String, sync: String, health: String, condition: String? = null, message: String? = null, progressingSince: String? = null, syncingSince: String? = null, why: Txt? = null, approval: ArgoApproval? = null): AttentionItem.OfModule {
    val failing = health == "Degraded" || health == "Missing"
    // A sync that runs long is what keeps an app Progressing: its time is told once, on the sync.
    val deletedSince = (approval as? ArgoApproval.Deletion)?.since
    val event = deletedSince?.let { ModuleEvent(txt(R.string.instances_deleting), it, lasting = true) } ?: syncingSince?.let { ModuleEvent(txt(R.string.now_argo_syncing), it, lasting = true) } ?: progressingSince?.let { ModuleEvent(raw("Progressing"), it, lasting = true) }
    val states = listOfNotNull(healthLabel(health).takeIf { syncingSince != null || progressingSince == null }, syncLabel(sync))
    val error = condition?.let { type -> raw(listOfNotNull(type, message?.let(ArgoConditions::cause)).joinToString(": ")) }
    val lines = listOfNotNull(states.takeIf { it.isNotEmpty() }?.joined(" · "), approval?.let(ArgoApprovals::said) ?: error ?: why)
    return AttentionItem.OfModule(
      kind,
      APP,
      Argo.GROUP,
      namespace,
      name,
      message = if (lines.isEmpty()) raw("") else lines.joined("\n"),
      failing = failing,
      // The worst thing about the app: its health, then its sync, then the type of the error Argo CD
      // reports (apps with a ComparisonError go together, apart from those with a SyncError).
      trouble =
        when {
          failing -> health
          approval != null -> Reason.APPROVAL
          sync == "OutOfSync" -> sync
          condition != null -> condition
          health == "Unknown" -> Reason.HEALTH_UNKNOWN
          syncingSince != null -> Reason.SYNC_RUNNING
          progressingSince != null -> Reason.PROGRESSING
          sync == "Synced" -> Reason.SUSPENDED
          else -> sync
        },
      event = event,
    )
  }

  /** The [health] of an app in words when it is not the good one: Argo CD's own, and "Health Unknown" for Unknown. */
  private fun healthLabel(health: String): Txt? =
    when (health) {
      "Healthy" -> null
      "Unknown" -> txt(R.string.argo_health_unknown)
      else -> raw(health)
    }

  /** The same for its [sync]. */
  private fun syncLabel(sync: String): Txt? =
    when (sync) {
      "Synced" -> null
      "Unknown" -> txt(R.string.argo_sync_unknown)
      else -> raw(sync)
    }

  /**
   * The Argo CD applications with something under way that [problems] does not list: an operation
   * asked, running or terminating, then the apps Progressing, each the longest under way first.
   * Only a busy app's operation is worked out, so a large list costs little. The ApplicationSets
   * that sync their apps by steps come before them, while those they synced last are not listed.
   */
  override fun underWay(read: ArgoLists, now: Instant): List<AttentionItem.OfModule> {
    val listed = troubled(read.apps, now).mapTo(mutableSetOf()) { it.namespace to it.name }
    val apps =
      read.apps
        .filter { (it.metadata.namespace to it.metadata.name) !in listed }
        .mapNotNull { app ->
          val sync = app.takeIf { it.busy }?.let(ArgoProgress::sync)?.takeIf { it.stage.running }
          when {
            sync != null -> moving(app, syncLine(sync), sync.startedAt?.toString(), SYNCING)
            app.health == "Progressing" -> moving(app, raw("Progressing"), Argo.progressingSince(app)?.toString(), PROGRESSING)
            else -> null
          }
        }
        .sortedWith(compareBy<AttentionItem.OfModule>({ it.trouble != SYNCING }, { it.event == null }, { it.event?.at?.let(Instant::parse) }, { it.name }, { it.namespace }))
    return read.sets.orEmpty().mapNotNull { set -> stepping(set, listed, now) } + apps
  }

  /** The step the ApplicationSet [set] is at, while no app of that step is [listed] and one was synced lately. */
  private fun stepping(set: JsonObject, listed: Set<Pair<String, String>>, now: Instant): AttentionItem.OfModule? {
    val steps = ArgoSteps.of(set)?.takeIf { ArgoSets.trouble(set) == null } ?: return null
    val (namespace, name) = Attention.named(set)
    if (steps.moving.none { recent(it.since, now) } || steps.moving.any { (namespace to it.name) in listed }) return null
    val said = ArgoSets.step(steps) ?: return null
    val event = ArgoSets.steppingSince(set)?.let { ModuleEvent(said, it, lasting = true) }
    return AttentionItem.OfModule(kind, ArgoSets.KIND, Argo.GROUP, namespace, name, message = said, failing = false, trouble = STEPS, event = event, underWay = true)
  }

  private fun moving(app: ArgoApp, said: Txt, since: String?, trouble: String) =
    AttentionItem.OfModule(kind, APP, Argo.GROUP, app.metadata.namespace, app.metadata.name, message = said, failing = false, trouble = trouble, event = since?.let { ModuleEvent(said, it, lasting = true) }, underWay = true)

  /** The stage of an operation, then how far it is: the hooks it runs, what it synced of all, the wave. */
  private fun syncLine(sync: ArgoSyncProgress): Txt =
    listOfNotNull(
        when (sync.stage) {
          ArgoOpStage.ASKED -> txt(R.string.argo_progress_asked)
          ArgoOpStage.TERMINATING -> txt(R.string.argo_progress_terminating)
          else -> txt(R.string.argo_progress_syncing)
        },
        sync.step?.let { txt(R.string.argo_progress_step, it) },
        if (sync.stage != ArgoOpStage.ASKED && sync.total > 0) txt(R.string.now_argo_count, sync.synced, sync.total) else null,
        sync.wave?.let { txt(R.string.argo_progress_wave, it) },
      )
      .joined(" · ")

  override fun changes(read: ArgoLists, now: Instant): List<Change> = synced(read.apps, now)

  /**
   * The syncs of each app that succeeded lately, its last one first: the end of its last operation,
   * or the last entry of its history when the app keeps no operation, then the entries before it.
   */
  internal fun synced(apps: List<ArgoApp>, now: Instant): List<Change> =
    apps.flatMap { app ->
      val history = app.status.history
      val last = history.lastOrNull()
      val latest = (app.status.operationState?.takeIf { it.phase == "Succeeded" }?.finishedAt ?: last?.deployedAt) to (last?.revision ?: app.status.sync.revision)
      (listOf(latest) + history.dropLast(1).reversed().map { it.deployedAt to it.revision }).mapNotNull { (written, of) ->
        val at = written?.let { runCatching { Instant.parse(it) }.getOrNull() }?.takeIf { QuietNow.recent(it, now) } ?: return@mapNotNull null
        val revision = of?.takeIf { it.isNotBlank() }?.let(::shortRevision)
        Change(APP, Argo.GROUP, app.metadata.namespace, app.metadata.name, revision?.let { txt(R.string.now_change_argo_revision, it) } ?: txt(R.string.now_change_argo), at)
      }
    }

  /** A Git commit as its first seven characters; a tag, a branch or a chart version as it is. */
  private fun shortRevision(revision: String): String = if (Argo.COMMIT.matches(revision)) revision.take(7) else revision

  override fun owners(read: ArgoLists): Map<WorkloadRef, Owner> = ArgoOwners.workloads(read.apps)

  override suspend fun owner(obj: MarkedObject, reads: OwnerReads): Owner? = ArgoOwners.of(obj.labels, obj.annotations, reads.on(kind))

  override val settles = true

  override fun settled(owner: Owner, read: ArgoLists?): Owner = ArgoOwners.settled(owner, read?.apps)

  override fun ownerAt(key: ObjectKey): Owner? = ArgoOwners.at(key)

  /** How many apps are synced, of how many. */
  override fun tile(read: ArgoLists?): ModuleTile =
    ModuleTile(read?.apps?.let { apps -> raw("${apps.count { it.sync == "Synced" }}/${apps.size}") }, plural(R.plurals.now_tile_apps, read?.apps?.size ?: 0))

  override val screen = ArgoAppsKey

  /** The projects of the cluster are offered for an app. */
  private val inProject = Naming("spec.project" to listOf(Named(ArgoProjects.KIND, Argo.GROUP, Named.Reach.ANY)))

  override fun form(group: String, kind: String): FormCustom? = inProject.takeIf { group == Argo.GROUP && kind == APP }

  override fun deletes(kind: String, group: String?): ModuleDelete? = ArgoDeletes.unread(kind, group)

  override suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? = ArgoDeletes.read(kube, kind, uid, path)

  override val reaching: List<Reaching> =
    listOf(Reaching.each(Argo.GROUP, "Application", "applications", takes = ArgoDeletes::reaches), Reaching(Argo.GROUP, ArgoSets.KIND, null) { kube, sets, _ -> ArgoDeletes.reachingSets(kube, sets) })

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == Argo.GROUP && kind == "Application") ArgoWrites.actions(obj) else emptyList()

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group != Argo.GROUP -> null
      kind == ArgoProjects.KIND -> ArgoProjects.page(obj, now)
      kind == ArgoSets.KIND -> ArgoSets.page(obj)
      else -> null
    }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      SYNCING -> R.string.now_group_argo_syncing
      STEPS -> R.string.now_group_argo_steps
      PROGRESSING -> R.string.now_group_argo_progressing
      Reason.GENERATOR -> R.string.now_group_app_sets
      Reason.HEALTH_UNKNOWN -> R.string.now_group_apps_unknown
      Reason.PROGRESSING -> R.string.now_group_apps_progressing
      Reason.SYNC_RUNNING -> R.string.now_group_apps_syncing
      Reason.APPROVAL -> R.string.now_group_apps_approval
      Reason.SUSPENDED -> R.string.now_group_apps_sync_off
      else -> if (trouble.endsWith("Error")) R.string.now_group_apps_error else R.string.now_group_apps
    }
}
