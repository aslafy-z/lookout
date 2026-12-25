package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.KindName
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.annotationsPatch
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.lock
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.kube.version
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The changes Lookout asks of Argo CD, each as the patch its own server writes. Bodies are built apart from the sending, so they can be read and tested. */
object ArgoWrites {

  /** Argo CD compares the application with its source again; [hard] also drops its cached manifests. */
  data class Refresh(override val namespace: String, override val name: String, val hard: Boolean) : ModuleWrite {
    override val module
      get() = IntegrationKind.ARGO_CD

    override val label
      get() = if (hard) R.string.write_argo_hard_refresh else R.string.write_argo_refresh

    override val title
      get() = if (hard) R.string.write_argo_hard_refresh_title else R.string.write_refresh_title

    override val done
      get() = if (hard) R.string.write_argo_hard_refresh_done else R.string.write_refresh_done

    override val effect
      get() = if (hard) R.string.write_argo_hard_refresh_effect else R.string.write_argo_refresh_effect

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(pathOf(api, namespace, name), refresh(hard))
  }

  /**
   * An Argo CD sync to [revision] (the app's target revision; null leaves it to Argo CD), with
   * [appOptions], the sync options of the app's own policy. [preview] is Argo CD's dry run: it
   * works out the sync without applying anything.
   */
  data class Sync(
    override val namespace: String,
    override val name: String,
    val revision: String?,
    val appOptions: List<String> = emptyList(),
    val prune: Boolean = false,
    val preview: Boolean = false,
    val outOfSyncOnly: Boolean = false,
    val force: Boolean = false,
  ) : ModuleWrite {
    override val module
      get() = IntegrationKind.ARGO_CD

    override val label
      get() = R.string.write_argo_sync

    override val title
      get() = R.string.write_argo_sync_title

    override val done
      get() = R.string.write_argo_sync_done

    override val effect
      get() = R.string.write_argo_sync_effect

    override val detail
      get() = R.string.write_argo_sync_detail

    override val parts
      get() =
        listOf(
          WritePart.Options(
            listOf(
              WritePart.Option(R.string.write_option_prune, prune, copy(prune = !prune)),
              WritePart.Option(R.string.write_option_preview, preview, copy(preview = !preview)),
              WritePart.Option(R.string.write_option_out_of_sync, outOfSyncOnly, copy(outOfSyncOnly = !outOfSyncOnly)),
              WritePart.Option(R.string.write_option_force, force, copy(force = !force)),
            )
          )
        )

    override val leads
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = operate(api, namespace, name, prunes = prune && !preview) { sync(this, it) }
  }

  /**
   * An Argo CD rollback to the entry [id] of the app's history, which deployed [revision] (what
   * the sheet shows; the request takes the entry as the app holds it when it is sent).
   * [preview] is Argo CD's dry run.
   */
  data class Rollback(
    override val namespace: String,
    override val name: String,
    val id: Long,
    val revision: String,
    val prune: Boolean = false,
    val preview: Boolean = false,
  ) : ModuleWrite {
    override val module
      get() = IntegrationKind.ARGO_CD

    override val label
      get() = R.string.write_rollback

    override val title
      get() = R.string.write_rollback_title

    override val done
      get() = R.string.write_argo_rollback_done

    override val effect
      get() = R.string.write_argo_rollback_effect

    override val detail
      get() = R.string.write_argo_rollback_detail

    override val parts
      get() =
        listOf(
          WritePart.Names(txt(R.string.write_argo_rollback_to, id, revision)),
          WritePart.Options(
            listOf(
              WritePart.Option(R.string.write_option_prune, prune, copy(prune = !prune)),
              WritePart.Option(R.string.write_option_preview, preview, copy(preview = !preview)),
            )
          ),
        )

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = operate(api, namespace, name) { rollback(this, it) }
  }

  /** Turns auto-sync on or off, its other settings kept ([autoSync]), and writes down when it went off, [at]. */
  data class AutoSync(override val namespace: String, override val name: String, val on: Boolean, val at: String? = null) : ModuleWrite {
    override val module
      get() = IntegrationKind.ARGO_CD

    override val label
      get() = if (on) R.string.write_argo_auto_sync_on else R.string.write_argo_auto_sync_off

    override val title
      get() = if (on) R.string.write_argo_auto_sync_on_title else R.string.write_argo_auto_sync_off_title

    override val done
      get() = if (on) R.string.write_argo_auto_sync_on_done else R.string.write_argo_auto_sync_off_done

    override val effect
      get() = if (on) R.string.write_argo_auto_sync_on_effect else R.string.write_argo_auto_sync_off_effect

    override val heldInGit
      get() = true

    override val seldom
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override fun askedAt(now: Instant) = copy(at = now.truncatedTo(ChronoUnit.SECONDS).toString())

    override suspend fun send(api: WriteApi): Sent {
      val path = pathOf(api, namespace, name)
      val current = api.get(path)
      val block = automated(current)
      val inPlace = block != null && ("enabled" in block || automated(api.wouldBe(path, ENABLED_OFF))?.text("enabled") == "false")
      // An ApplicationSet owns the annotations of the apps it makes.
      val set = madeBy(current)
      val body = autoSync(on, current, inPlace, at.takeIf { set == null })
      checkTxt(on || inPlace || set == null) { txt(R.string.write_argo_auto_sync_of_set, set.orEmpty()) }
      val settings = if (inPlace) block else kept(current)
      val prunes = on && settings?.text("prune") == "true"
      val heals = on && settings?.text("selfHeal") == "true"
      val caution = joined("\n", set?.let { txt(R.string.write_argo_auto_sync_set, it) }, if (prunes) pruned(current) else null, if (heals) healed(current) else null)
      return api.patch(path, body).copy(caution = caution)
    }
  }

  /** Stops the operation running on an Argo CD application. */
  data class Terminate(override val namespace: String, override val name: String) : ModuleWrite {
    override val module
      get() = IntegrationKind.ARGO_CD

    override val label
      get() = R.string.write_argo_terminate

    override val title
      get() = R.string.write_argo_terminate_title

    override val done
      get() = R.string.write_argo_terminate_done

    override val effect
      get() = R.string.write_argo_terminate_effect

    override val leads
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent {
      val path = pathOf(api, namespace, name)
      return api.patch(path, terminate(api.get(path)))
    }
  }

  /**
   * Approves what the application waits to delete since [since]: what the sync that started then
   * prunes, or for a [deletion] what the application deployed. The approval is of that very time,
   * which Argo CD takes, so that it is none for what starts later, whatever the phone's clock says.
   */
  data class Approve(override val namespace: String, override val name: String, val since: String, val deletion: Boolean) : ModuleWrite {
    override val module
      get() = IntegrationKind.ARGO_CD

    override val label
      get() = if (deletion) R.string.write_argo_approve_deletion else R.string.write_argo_approve_prune

    override val title
      get() = if (deletion) R.string.write_argo_approve_deletion_title else R.string.write_argo_approve_prune_title

    override val done
      get() = if (deletion) R.string.write_argo_approve_deletion_done else R.string.write_argo_approve_prune_done

    override val effect
      get() = if (deletion) R.string.write_argo_approve_deletion_effect else R.string.write_argo_approve_prune_effect

    override val destructive
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent {
      val path = pathOf(api, namespace, name)
      val current = api.get(path)
      val body = approve(this, current)
      val goes = if (deletion) deployed(current) else waiting(current)
      return api.patch(path, body).copy(caution = joined("\n", goes, madeBy(current)?.let { txt(R.string.write_argo_approve_set, it) }))
    }
  }

  /** What a person can do to the Application [obj], given its state. */
  fun actions(obj: JsonObject): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    val app = runCatching { KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), obj) }.getOrNull() ?: return emptyList()
    // An app with several sources has a revision per source: Argo CD takes each source's own.
    val revision = if (app.spec.sources.isEmpty()) app.spec.source?.targetRevision else null
    // Nothing goes on before it.
    val approve = ArgoApprovals.asked(app)?.let { Approve(namespace, name, it.since, deletion = it is ArgoApproval.Deletion) }
    val main =
      when {
        // While an operation runs no other can start: the one change left is to stop it.
        app.busy -> Terminate(namespace, name)
        // Argo CD's server refuses to sync an application that is being deleted.
        app.metadata.deletionTimestamp != null -> null
        else -> Sync(namespace, name, revision, app.spec.syncPolicy?.syncOptions.orEmpty())
      }
    // An app that has only ever been synced by hand is not offered a policy of its own; an operation goes on whatever the policy.
    val auto = if (app.autoSync && !app.busy || app.autoSyncOff) AutoSync(namespace, name, on = !app.autoSync) else null
    return listOfNotNull(approve, main, Refresh(namespace, name, hard = false), Refresh(namespace, name, hard = true), auto)
  }

  /** An Argo CD Application at [version], the one [KnownVersions] picks for the cluster. */
  fun path(version: String, namespace: String, name: String) = "/apis/${Argo.GROUP}/$version/namespaces/$namespace/applications/$name"

  /** What the Argo CD UI sends for Refresh: the controller compares again and removes the annotation. */
  fun refresh(hard: Boolean): String = annotationsPatch("argocd.argoproj.io/refresh" to if (hard) "hard" else "normal")

  /**
   * The operation the Argo CD server writes for `argocd app sync`, on [current], the Application
   * as it is now: refused while another operation is on it, as the server does.
   */
  fun sync(action: Sync, current: JsonObject): String {
    checkTxt(current["operation"] == null) { txt(R.string.write_argo_operation_running) }
    val options = (action.appOptions + listOfNotNull(if (action.outOfSyncOnly) "ApplyOutOfSyncOnly=true" else null)).distinct()
    return buildJsonObject {
      lock(current)
      putJsonObject("operation") {
        putJsonObject("initiatedBy") { put("username", "lookout") }
        putJsonObject("sync") {
          action.revision?.let { put("revision", it) }
          if (action.prune) put("prune", true)
          if (action.preview) put("dryRun", true)
          putJsonObject("syncStrategy") { putJsonObject("hook") { if (action.force) put("force", true) } }
          if (options.isNotEmpty()) put("syncOptions", JsonArray(options.map { JsonPrimitive(it) }))
        }
      }
    }.toString()
  }

  /** The approval [action] gives [current], the Application as it is now: refused once it waits for another one, or for none. */
  fun approve(action: Approve, current: JsonObject): String {
    val asked = ArgoApprovals.asked(KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), current))
    checkTxt(asked?.since == action.since && (asked is ArgoApproval.Deletion) == action.deletion) { txt(R.string.write_argo_approve_past) }
    return annotationsPatch(ArgoApprovals.APPROVED to action.since)
  }

  /** Where the `automated` block of an app waits while Lookout has auto-sync off. */
  const val AUTO_SYNC_KEPT = "lookout.nerds.casa/auto-sync"

  /** When Lookout turned auto-sync off, while it is. */
  const val AUTO_SYNC_OFF_AT = "lookout.nerds.casa/auto-sync-off-at"

  /** What tells whether the Argo CD of the cluster knows `enabled` (since 3.1): its CRD drops the field otherwise. */
  private const val ENABLED_OFF = """{"spec":{"syncPolicy":{"automated":{"enabled":false}}}}"""

  private fun automated(app: JsonObject): JsonObject? = app.at("spec", "syncPolicy", "automated") as? JsonObject

  /** The `automated` block of [app] that waits in its annotation, null when none does. */
  private fun kept(app: JsonObject): JsonObject? =
    app.text("metadata", "annotations", AUTO_SYNC_KEPT)?.let { runCatching { KubeClient.json.parseToJsonElement(it) as? JsonObject }.getOrNull() }

  /** The kinds that take others or data with them, told first of what a prune deletes. */
  private val HEAVY = listOf("Namespace", "CustomResourceDefinition", "PersistentVolumeClaim", "StatefulSet")

  /** How many of the objects a sync deletes or sets back are named. */
  private const val NAMED = 5

  /**
   * What a sync of [app] that prunes deletes: the objects its last comparison found in the cluster and no longer in the
   * source. Null when there is none. One annotated `Prune=false` stays, which the comparison does not tell.
   */
  fun pruned(app: JsonObject): Txt? = pruned(leftOver(app))

  private fun pruned(goes: List<JsonElement>): Txt? = if (goes.isEmpty()) null else plural(R.plurals.write_argo_prunes, goes.size, goes.size, named(goes))

  /** The objects of [app] that its last comparison found left over, the heavy ones first; those among [only] when the sync is limited to some. */
  private fun leftOver(app: JsonObject, only: List<JsonElement> = emptyList()): List<JsonElement> =
    heavyFirst(app.list("status", "resources").filter { it.text("requiresPruning") == "true" && it.text("hook") != "true" && (only.isEmpty() || only.any { o -> same(o, it) }) })

  /**
   * What the sync of [app] deletes once it is approved: what it says it asks for, then what the
   * last comparison found left over. One of what the sync is of tells it all: what is asked for is
   * then said only when that list does not name it.
   */
  private fun waiting(app: JsonObject): Txt? {
    val asked = ArgoApprovals.asked(KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), app)) as? ArgoApproval.Prune
    val goes = leftOver(app, app.list("status", "operationState", "operation", "sync", "resources"))
    val whole = comparedAsSynced(app)
    val told = whole && asked != null && asked.more < goes.size && goes.take(NAMED).any { spelled(it) == asked.first }
    return joined(
      "\n",
      asked?.takeUnless { told }?.let { txt(R.string.write_argo_approve_asks, it.asks) },
      pruned(goes),
      if (whole) null else txt(R.string.write_argo_approve_other),
    )
  }

  /**
   * Whether the last comparison of [app] is of the revision and the source of the sync that runs: a
   * sync keeps those it started with, while the app is compared again at each new commit. One of
   * local manifests is of no revision.
   */
  private fun comparedAsSynced(app: JsonObject): Boolean {
    val state = app.at("status", "operationState")
    val synced = state.at("syncResult")
    val compared = app.at("status", "sync")
    val (source, revision) = if (synced.list("sources").isEmpty()) "source" to "revision" else "sources" to "revisions"
    val at = synced.at(revision)
    return at != null && at == compared.at(revision) && synced.at(source) == compared.at("comparedTo", source) && state.list("operation", "sync", "manifests").isEmpty()
  }

  /** What goes with [app] once it is deleted: the objects it deployed. Null when there is none. */
  private fun deployed(app: JsonObject): Txt? {
    val goes = app.list("status", "resources")
    return if (goes.isEmpty()) null else plural(R.plurals.write_argo_deletes, goes.size, goes.size, named(heavyFirst(goes)))
  }

  private fun heavyFirst(resources: List<JsonElement>): List<JsonElement> = resources.sortedBy { r -> HEAVY.indexOf(r.text("kind")).let { if (it < 0) HEAVY.size else it } }

  private fun same(a: JsonElement, b: JsonElement): Boolean = listOf("group", "kind", "namespace", "name").all { a.text(it).orEmpty() == b.text(it).orEmpty() }

  /** What self-heal sets back to the source of [app]: the objects its last comparison found to differ. Null when there is none. */
  private fun healed(app: JsonObject): Txt? {
    val differ = app.list("status", "resources").filter { it.text("status") == "OutOfSync" && it.text("requiresPruning") != "true" && it.text("hook") != "true" }
    return if (differ.isEmpty()) null else plural(R.plurals.write_argo_heals, differ.size, differ.size, named(differ))
  }

  /** The first of [resources] by name, and how many more there are. */
  private fun named(resources: List<JsonElement>): Txt {
    val told = resources.take(NAMED).joinToString { spelled(it) }
    return if (resources.size > NAMED) txt(R.string.now_argo_objects, told, resources.size - NAMED) else raw(told)
  }

  private fun spelled(resource: JsonElement): String = KindName(resource.text("kind"), resource.text("name").orEmpty()).text

  /** The name of the ApplicationSet that made [app], null for an app of its own. */
  private fun madeBy(app: JsonObject): String? = app.list("metadata", "ownerReferences").firstOrNull { it.text("kind") == ArgoSets.KIND }?.text("name")

  /**
   * Turns auto-sync [on] or off on [current], the Application as it is now, so that what its
   * `automated` block sets (prune, self-heal) comes back with it: the block is changed [inPlace]
   * where its `enabled` is known, else moved to an annotation. Another annotation says when it
   * went off, [at]. Refused off while an operation runs, which would go on.
   */
  fun autoSync(on: Boolean, current: JsonObject, inPlace: Boolean, at: String? = null): String {
    val automated = automated(current)
    val active = automated != null && automated.text("enabled") != "false"
    checkTxt(active != on) { txt(if (on) R.string.write_argo_auto_sync_is_on else R.string.write_argo_auto_sync_is_off) }
    checkTxt(on || current["operation"] == null) { txt(R.string.write_argo_operation_running) }
    val annotation = current.text("metadata", "annotations", AUTO_SYNC_KEPT)
    val kept = kept(current)
    checkTxt(!on || inPlace || kept != null) { txt(R.string.write_argo_auto_sync_not_kept) }
    return buildJsonObject {
      putJsonObject("metadata") {
        current.text("metadata", "resourceVersion")?.let { put("resourceVersion", it) }
        val notes = buildJsonObject {
          // Settings kept from another time go once the block tells its own.
          if (!inPlace || annotation != null) put(AUTO_SYNC_KEPT, if (on || inPlace) JsonNull else JsonPrimitive(automated.toString()))
          if (!on && at != null) put(AUTO_SYNC_OFF_AT, at)
          else if (current.text("metadata", "annotations", AUTO_SYNC_OFF_AT) != null) put(AUTO_SYNC_OFF_AT, JsonNull)
        }
        if (notes.isNotEmpty()) put("annotations", notes)
      }
      putJsonObject("spec") {
        putJsonObject("syncPolicy") {
          put("automated", if (inPlace) buildJsonObject { put("enabled", on) } else if (on && kept != null) kept else JsonNull)
        }
      }
    }.toString()
  }

  /**
   * The operation the Argo CD server writes for `argocd app rollback`, on [current], the
   * Application as it is now: a sync to the revision and source of the history entry, applied
   * without hooks, with the app's own sync options. Refused as the server refuses it: while
   * auto-sync is on (it would undo the rollback), while another operation is on the app, and
   * for an entry that kept no source.
   */
  fun rollback(action: Rollback, current: JsonObject): String {
    val automated = current.at("spec", "syncPolicy", "automated") as? JsonObject
    checkTxt(automated == null || automated.text("enabled") == "false") { txt(R.string.write_argo_rollback_auto_sync) }
    checkTxt(current["operation"] == null) { txt(R.string.write_argo_operation_running) }
    val entry = (current.at("status", "history") as? JsonArray).orEmpty().firstOrNull { it.text("id") == action.id.toString() } as? JsonObject
    if (entry == null) refuse(txt(R.string.write_argo_no_deployment, action.id))
    val source = entry["source"] as? JsonObject
    val sources = (entry["sources"] as? JsonArray).orEmpty()
    checkTxt(source != null || sources.isNotEmpty()) { txt(R.string.write_argo_no_source) }
    val options = (current.at("spec", "syncPolicy", "syncOptions") as? JsonArray).orEmpty()
    return buildJsonObject {
      lock(current)
      putJsonObject("operation") {
        putJsonObject("initiatedBy") { put("username", "lookout") }
        putJsonObject("sync") {
          if (sources.isEmpty()) {
            entry.text("revision")?.let { put("revision", it) }
            source?.let { put("source", it) }
          } else {
            entry["revisions"]?.let { put("revisions", it) }
            put("sources", JsonArray(sources))
          }
          if (action.prune) put("prune", true)
          if (action.preview) put("dryRun", true)
          putJsonObject("syncStrategy") { putJsonObject("apply") {} }
          if (options.isNotEmpty()) put("syncOptions", JsonArray(options))
        }
      }
    }.toString()
  }

  /**
   * Refuses a sync or a rollback of [current], the Application as it is now, while the sync windows of its [project]
   * let no manual sync through, as the Argo CD server does. The controller, which reads the operation written here,
   * would keep it running instead and apply it by itself once the windows allow it.
   */
  fun window(current: JsonObject, project: JsonObject, now: Instant) {
    val app = KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), current)
    val block = SyncWindows.block(SyncWindow.of(project), app, now) ?: return
    val why = if (block.unreadable) R.string.write_argo_window_unreadable else if (block.byDeny) R.string.write_argo_window_deny else R.string.write_argo_window_outside
    checkTxt(block.manual) { txt(why, project.text("metadata", "name").orEmpty()) }
  }

  /** The project of [current], an Application: an app that names none is in Argo CD's own, `default`. */
  fun projectOf(current: JsonObject): String = current.text("spec", "project")?.ifEmpty { null } ?: "default"

  /** What `argocd app terminate-op` makes the server write: the running operation's phase set to Terminating. */
  fun terminate(current: JsonObject): String {
    checkTxt(current["operation"] != null && current.at("status", "operationState") != null) { txt(R.string.write_argo_no_operation) }
    return buildJsonObject {
      lock(current)
      putJsonObject("status") { putJsonObject("operationState") { put("phase", "Terminating") } }
    }.toString()
  }

  private suspend fun pathOf(api: WriteApi, namespace: String, name: String): String = path(api.version(Argo.GROUP, "Application"), namespace, name)

  /** Writes the operation [body] makes of the app as it is now, unless a sync window holds it; one that [prunes] names what it deletes. */
  private suspend fun operate(api: WriteApi, namespace: String, name: String, prunes: Boolean = false, body: (JsonObject) -> String): Sent {
    val path = pathOf(api, namespace, name)
    val app = api.get(path)
    val operation = body(app)
    val caution = held(app, namespace, api)
    return api.patch(path, operation).copy(caution = joined("\n", caution, if (prunes) pruned(app) else null))
  }

  /**
   * Refuses an operation on [app] while its project's sync windows hold manual syncs ([window]).
   * Gives what to say when these credentials cannot read the project: whether a window holds the operation is then unknown.
   */
  private suspend fun held(app: JsonObject, namespace: String, api: WriteApi): Txt? {
    val unknown = txt(R.string.write_argo_window_unknown)
    val version = api.versionOf(Argo.GROUP, ArgoProjects.KIND) ?: return unknown
    val name = projectOf(app)
    val project =
      try {
        // The project lives in Argo CD's namespace, which may not be the app's: it is looked up by name.
        ArgoProjects.pick(api.get(ArgoProjects.namedPath(version, name)), name, namespace)
      } catch (e: KubeApiException) {
        // Credentials for one namespace may still read it there.
        try {
          api.get(ArgoProjects.path(version, namespace, name))
        } catch (e: KubeApiException) {
          return unknown
        }
      } ?: return null
    window(app, project, Instant.now())
    return null
  }
}
