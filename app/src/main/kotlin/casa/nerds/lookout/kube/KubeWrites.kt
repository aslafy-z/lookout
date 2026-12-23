package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.integrations.ArgoProjects
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.TxtException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/** A change the user asked for, described so the confirmation sheet can name it. */
sealed interface WriteAction {
  val namespace: String
  val name: String

  data class Restart(val kind: String, override val namespace: String, override val name: String) : WriteAction

  /**
   * Sets the replicas of a workload from [from] to [to]. [autoscaler] names the
   * HorizontalPodAutoscaler that sets them, when one does: it puts its own count back at its next
   * sync, and the sheet says so.
   */
  data class Scale(val kind: String, override val namespace: String, override val name: String, val from: Int, val to: Int, val autoscaler: AutoscalerHold? = null) : WriteAction

  /** Sets the range of the HorizontalPodAutoscaler [name] from [fromMin] to [fromMax] to [min] to [max]. */
  data class AutoscalerRange(override val namespace: String, override val name: String, val fromMin: Int, val fromMax: Int, val min: Int, val max: Int) : WriteAction

  /**
   * Deletes the object at [path], a [kind] of [group], and only the one the page read as [uid].
   * What it owns goes after it, in the background, as kubectl deletes. A pod a controller
   * [owned] is replaced by it. [force] is for a pod past its grace period: the API server
   * forgets it at once, without waiting for its kubelet. Sent only with a fresh unlock, see
   * [casa.nerds.lookout.data.Unlocked].
   */
  data class Delete(
    val path: String,
    val kind: String,
    val group: String?,
    override val namespace: String,
    override val name: String,
    val uid: String?,
    val force: Boolean = false,
    val owned: Boolean = false,
  ) : WriteAction

  /** Deleting a node shell pod Lookout created; any other pod is refused, see [KubeNodeShell.deleteOptions]. Sent only with a fresh unlock. */
  data class DeleteNodeShell(override val namespace: String, override val name: String) : WriteAction

  /** Argo CD compares the application with its source again; [hard] also drops its cached manifests. */
  data class ArgoRefresh(override val namespace: String, override val name: String, val hard: Boolean) : WriteAction

  /**
   * An Argo CD sync to [revision] (the app's target revision; null leaves it to Argo CD), with
   * [appOptions], the sync options of the app's own policy. [preview] is Argo CD's dry run: it
   * works out the sync without applying anything.
   */
  data class ArgoSync(
    override val namespace: String,
    override val name: String,
    val revision: String?,
    val appOptions: List<String> = emptyList(),
    val prune: Boolean = false,
    val preview: Boolean = false,
    val outOfSyncOnly: Boolean = false,
    val force: Boolean = false,
  ) : WriteAction

  /**
   * An Argo CD rollback to the entry [id] of the app's history, which deployed [revision] (what
   * the sheet shows; the request takes the entry as the app holds it when it is sent).
   * [preview] is Argo CD's dry run.
   */
  data class ArgoRollback(
    override val namespace: String,
    override val name: String,
    val id: Long,
    val revision: String,
    val prune: Boolean = false,
    val preview: Boolean = false,
  ) : WriteAction

  /** Stops the operation running on an Argo CD application. */
  data class ArgoTerminate(override val namespace: String, override val name: String) : WriteAction

  /** Asks Flux to reconcile the object at [path] now; [force] makes a HelmRelease ([helm]) upgrade even when nothing changed. */
  data class FluxReconcile(val path: String, override val namespace: String, override val name: String, val helm: Boolean, val force: Boolean = false) : WriteAction

  /** Tells Crossplane to leave the composite or managed resource at [path] alone, or to act on it again. [namespace] is empty for one of the whole cluster. */
  data class CrossplanePause(val path: String, override val namespace: String, override val name: String, val pause: Boolean) : WriteAction

  /** Suspends the Flux object at [path], or resumes it. */
  data class FluxSuspend(val path: String, override val namespace: String, override val name: String, val suspend: Boolean) : WriteAction

  /** Has cert-manager issue the Certificate at [path] again. */
  data class RenewCertificate(val path: String, override val namespace: String, override val name: String) : WriteAction

  /** A rolling restart of the CloudNativePG cluster at [path]. */
  data class DatabaseRestart(val path: String, override val namespace: String, override val name: String) : WriteAction

  /** A switchover of the CloudNativePG cluster at [path] from [primary] to [instance], one of [candidates]. */
  data class DatabasePromote(val path: String, override val namespace: String, override val name: String, val primary: String, val candidates: List<String>, val instance: String) : WriteAction

  /** Makes the Backup [backup] now from the Velero Schedule [name]'s template; the name is set when the person asks, see [VeleroWrites.timestamped]. */
  data class VeleroBackupNow(override val namespace: String, override val name: String, val backup: String) : WriteAction

  /** Pauses the Velero Schedule at [path], or unpauses it. */
  data class VeleroPause(val path: String, override val namespace: String, override val name: String, val pause: Boolean) : WriteAction

  /** Restores the whole Velero Backup [name] into the namespaces it was taken from, as the Restore [restore], named when the person asks. */
  data class VeleroRestore(override val namespace: String, override val name: String, val restore: String) : WriteAction

  /** Asks Velero to delete the Backup [name], [uid], with its files and snapshots, through a DeleteBackupRequest. */
  data class VeleroDeleteBackup(override val namespace: String, override val name: String, val uid: String) : WriteAction

  /**
   * Asks Velero for the files [targets] (a log, a resource list, results) of the backup or
   * restore [name], of kind [ownerKind], through DownloadRequests, the first named [request] when
   * the person asks ([VeleroFiles.requestName]). What is sent is the first request; the data
   * layer then waits for its link, reads the file and deletes the requests it made.
   */
  data class VeleroDownload(override val namespace: String, override val name: String, val ownerKind: String, val targets: List<String>, val request: String) : WriteAction

  /** Makes the Snapshot [snapshot] now from the Kopiur SnapshotPolicy [name]; the name is set when the person asks, see [KopiurWrites.manualName]. */
  data class KopiurBackupNow(override val namespace: String, override val name: String, val snapshot: String) : WriteAction

  /** Suspends the Kopiur object of [kind] at [path], or resumes it. */
  data class KopiurSuspend(val path: String, override val namespace: String, override val name: String, val kind: String, val suspend: Boolean) : WriteAction

  /** Asks the Kopiur Maintenance or replication of [kind] at [path] to run now, stamped [at] when the person asks; [full] picks the full pass of a Maintenance. */
  data class KopiurRun(val path: String, override val namespace: String, override val name: String, val kind: String, val full: Boolean, val at: String) : WriteAction

  /** Restores the Kopiur Snapshot [name], taken from the claim [claim], into the new claim [target], as the Restore [restore]; both named when the person asks. */
  data class KopiurRestore(override val namespace: String, override val name: String, val restore: String, val claim: String, val target: String) : WriteAction

  /** Marks the node [name] unschedulable, or schedulable again. Pods already on it stay. */
  data class Cordon(override val name: String, val cordon: Boolean) : WriteAction {
    override val namespace: String get() = ""
  }

  /**
   * Evicts the pod [uid] of a node being drained, as `kubectl drain` does: a PodDisruptionBudget
   * may refuse it for now, and it is refused if another pod took the name since.
   */
  data class Evict(override val namespace: String, override val name: String, val uid: String) : WriteAction

  /** Starts a Job named [job] from the CronJob's template now; the name is set when the person asks, see [WorkloadWrites.jobName]. */
  data class RunCronJob(override val namespace: String, override val name: String, val job: String) : WriteAction

  /** Suspends a CronJob's schedule, or resumes it. */
  data class CronSuspend(override val namespace: String, override val name: String, val suspend: Boolean) : WriteAction

  /**
   * Takes a workload of [kind] (a Deployment, a StatefulSet or a DaemonSet) from revision [from],
   * running [fromImages], back to [revision], running [images] and kept by [holder]: a
   * ReplicaSet of a Deployment, a ControllerRevision of the others. [history] are the revisions
   * it can go back to, newest first, for the sheet to pick from.
   */
  data class Rollback(
    override val namespace: String,
    override val name: String,
    val holder: String,
    val from: Long,
    val fromImages: List<String>,
    val revision: Long,
    val images: List<String>,
    val kind: String = "Deployment",
    val history: List<RollbackTarget> = emptyList(),
  ) : WriteAction

  /** Holds the rollout of a Deployment where it is, or lets it go on (`spec.paused`). */
  data class RolloutPause(override val namespace: String, override val name: String, val pause: Boolean) : WriteAction

  /**
   * One targeted [edit] of the object at [path], which the page read at [resourceVersion]: it
   * is refused if the object changed since.
   */
  data class Edit(val path: String, override val namespace: String, override val name: String, val resourceVersion: String, val edit: ObjectEdit) : WriteAction

  /**
   * The object at [path] changed into [edited], written as YAML from [base]: both without the
   * fields the API server owns ([YamlEdit.clean]). Only what differs is sent, and it is refused
   * if what can be edited of the object is not [base] any more.
   */
  data class EditYaml(val path: String, override val namespace: String, override val name: String, val base: JsonObject, val edited: JsonObject) : WriteAction {
    /** Without the objects, which may hold a Secret's values. */
    override fun toString() = "EditYaml($path)"
  }

  /**
   * Creates [obj], a [kind] read from a document of YAML ([YamlCreate.read]), in the collection at
   * [path]. [name] is the `generateName` when the document has no name; [namespace] is empty for
   * a kind of the whole cluster.
   */
  data class Create(val path: String, override val namespace: String, override val name: String, val kind: String, val obj: JsonObject) : WriteAction
}

/** A scale refused because the replicas are not the count it was asked from: [live] is the count the cluster has now. */
class ScaleMovedException(val live: Int, from: Int, cause: Throwable? = null) : TxtException(txt(R.string.write_scale_moved, live, from), cause)

/**
 * A request as it was sent, or as a dry run checked it: what the confirmation sheet shows. An
 * edit also gives [diff], the object as the API server answered it against the object before;
 * a creation gives [created], the name the API server answered with (made from `generateName`
 * when the document had no name); a delete gives [stays], null when the object is gone, else the
 * finalizers that hold it (none when only its grace period does). [caution] is what could not be
 * checked of the change and may still hold it.
 */
data class Sent(val method: String, val path: String, val body: String?, val diff: List<DiffLine>? = null, val created: String? = null, val stays: List<String>? = null, val caution: Txt? = null)

/**
 * The calls that change the objects of a cluster. Each one can run as a server-side dry run
 * first, and every change carries the field manager "lookout" so it shows up as such. What a
 * command does inside a container goes through [KubeExec], which has no dry run.
 */
class KubeWrites(private val server: String, private val http: OkHttpClient) {

  /** Sends [action]. An object of an integration kind is written at the version [versionOf] gives, the one its designed code knows. */
  suspend fun apply(action: WriteAction, dryRun: Boolean, versionOf: VersionOf = { g, k -> KnownVersions.of(g, k)?.versions?.first() }): Sent =
    when (action) {
      is WriteAction.Restart -> {
        val type = type(action.kind, RESTARTABLE)
        // A paused Deployment takes the change and replaces no pod until it is resumed: refused, as kubectl refuses it.
        if (action.kind == "Deployment") WorkloadWrites.checkRestart(get(type.path(action.namespace, action.name)))
        // What `kubectl rollout restart` does: a new pod template annotation starts a rollout.
        val body = """{"spec":{"template":{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":"${Instant.now()}"}}}}}"""
        send("PATCH", type.path(action.namespace, action.name), body, STRATEGIC_MERGE, dryRun)
      }
      is WriteAction.Scale -> {
        val path = type(action.kind, SCALABLE).path(action.namespace, action.name)
        // A ReplicaSet a Deployment owns is scaled by it: a count set here would be put back at once.
        if (action.kind == "ReplicaSet") checkTxt(WorkloadWrites.controller(get(path)) == null) { txt(R.string.write_scale_owned) }
        scale("$path/scale", action.from, action.to, dryRun)
      }
      is WriteAction.AutoscalerRange -> {
        checkTxt(action.min in 1..action.max) { txt(R.string.write_range_invalid) }
        send("PATCH", ResourceTypes.forKind("HorizontalPodAutoscaler")!!.path(action.namespace, action.name), """{"spec":{"minReplicas":${action.min},"maxReplicas":${action.max}}}""", MERGE, dryRun)
      }
      // The dry run is asked for in the options too; the request shown is the one that deletes.
      is WriteAction.Delete -> {
        val answer = exchange("DELETE", action.path, Deletes.options(action.uid, action.force, dryRun), JSON, dryRun)
        val stays = runCatching { KubeClient.json.decodeFromString(JsonObject.serializer(), answer) }.getOrNull()?.let(Deletes::stays)
        Sent("DELETE", action.path, Deletes.options(action.uid, action.force), stays = stays)
      }
      is WriteAction.DeleteNodeShell -> {
        val path = ResourceTypes.forKind("Pod")!!.path(action.namespace, action.name)
        val pod = get(path)
        // The dry run is asked for in the options too; the request shown is the one that deletes.
        send("DELETE", path, KubeNodeShell.deleteOptions(pod, dryRun), JSON, dryRun).copy(body = KubeNodeShell.deleteOptions(pod))
      }
      is WriteAction.ArgoRefresh -> send("PATCH", IntegrationWrites.argoPath(argoVersion(versionOf), action.namespace, action.name), IntegrationWrites.argoRefresh(action.hard), MERGE, dryRun)
      is WriteAction.ArgoSync -> {
        val path = IntegrationWrites.argoPath(argoVersion(versionOf), action.namespace, action.name)
        val app = get(path)
        val body = IntegrationWrites.argoSync(action, app)
        val caution = argoWindow(app, action.namespace, versionOf)
        send("PATCH", path, body, MERGE, dryRun).copy(caution = caution)
      }
      is WriteAction.ArgoRollback -> {
        val path = IntegrationWrites.argoPath(argoVersion(versionOf), action.namespace, action.name)
        val app = get(path)
        val body = IntegrationWrites.argoRollback(action, app)
        val caution = argoWindow(app, action.namespace, versionOf)
        send("PATCH", path, body, MERGE, dryRun).copy(caution = caution)
      }
      is WriteAction.ArgoTerminate -> {
        val path = IntegrationWrites.argoPath(argoVersion(versionOf), action.namespace, action.name)
        send("PATCH", path, IntegrationWrites.argoTerminate(get(path)), MERGE, dryRun)
      }
      is WriteAction.FluxReconcile -> send("PATCH", action.path, IntegrationWrites.fluxReconcile(action.force, Instant.now()), MERGE, dryRun)
      is WriteAction.CrossplanePause -> send("PATCH", action.path, IntegrationWrites.crossplanePause(action.pause), MERGE, dryRun)
      is WriteAction.FluxSuspend -> send("PATCH", action.path, IntegrationWrites.fluxSuspend(action.suspend), MERGE, dryRun)
      is WriteAction.DatabaseRestart -> send("PATCH", action.path, IntegrationWrites.databaseRestart(Instant.now()), MERGE, dryRun)
      // cert-manager and CloudNativePG keep their status behind the status subresource.
      is WriteAction.RenewCertificate -> send("PATCH", action.path + "/status", IntegrationWrites.renewCertificate(get(action.path), Instant.now()), MERGE, dryRun)
      is WriteAction.DatabasePromote -> send("PATCH", action.path + "/status", IntegrationWrites.databasePromote(get(action.path), action.instance, Instant.now()), MERGE, dryRun)
      is WriteAction.VeleroBackupNow -> {
        val schedule = get(VeleroWrites.collection(veleroVersion(versionOf, "Schedule"), "schedules", action.namespace) + "/" + action.name)
        val version = veleroVersion(versionOf, "Backup")
        send("POST", VeleroWrites.collection(version, "backups", action.namespace), VeleroWrites.backupFromSchedule(schedule, action.backup, version), JSON, dryRun)
      }
      is WriteAction.VeleroPause -> send("PATCH", action.path, VeleroWrites.pause(action.pause), MERGE, dryRun)
      is WriteAction.VeleroRestore -> {
        val version = veleroVersion(versionOf, "Restore")
        send("POST", VeleroWrites.collection(version, "restores", action.namespace), VeleroWrites.restore(action.namespace, action.name, action.restore, version), JSON, dryRun)
      }
      is WriteAction.VeleroDeleteBackup -> {
        val version = veleroVersion(versionOf, "DeleteBackupRequest")
        send("POST", VeleroWrites.collection(version, "deletebackuprequests", action.namespace), VeleroWrites.deleteRequest(action.namespace, action.name, action.uid, version), JSON, dryRun)
      }
      is WriteAction.VeleroDownload -> {
        val version = veleroVersion(versionOf, "DownloadRequest")
        send("POST", VeleroWrites.collection(version, "downloadrequests", action.namespace), VeleroFiles.request(action.namespace, action.request, action.targets.first(), action.name, version), JSON, dryRun)
      }
      is WriteAction.KopiurBackupNow -> {
        val version = kopiurVersion(versionOf, "Snapshot")
        send("POST", KopiurWrites.collection(version, "snapshots", action.namespace), KopiurWrites.backupNow(action.namespace, action.name, action.snapshot, version), JSON, dryRun)
      }
      is WriteAction.KopiurSuspend -> send("PATCH", action.path, KopiurWrites.suspend(action.kind, action.suspend), MERGE, dryRun)
      is WriteAction.KopiurRun -> send("PATCH", action.path, KopiurWrites.run(action.kind, action.at, action.full), MERGE, dryRun)
      is WriteAction.KopiurRestore -> {
        val claim = get(ResourceTypes.forKind("PersistentVolumeClaim")!!.path(action.namespace, action.claim))
        val version = kopiurVersion(versionOf, "Restore")
        send("POST", KopiurWrites.collection(version, "restores", action.namespace), KopiurWrites.restore(action.namespace, action.name, action.restore, action.target, claim, version), JSON, dryRun)
      }
      is WriteAction.Cordon -> send("PATCH", ResourceTypes.forKind("Node")!!.path(null, action.name), WorkloadWrites.cordon(action.cordon), MERGE, dryRun)
      // The dry run is asked for in the delete options too; the request shown is the one that evicts.
      is WriteAction.Evict ->
        send("POST", Drain.evictionPath(action.namespace, action.name), Drain.eviction(action.namespace, action.name, action.uid, dryRun), JSON, dryRun)
          .copy(body = Drain.eviction(action.namespace, action.name, action.uid))
      is WriteAction.CronSuspend -> send("PATCH", ResourceTypes.forKind("CronJob")!!.path(action.namespace, action.name), WorkloadWrites.cronSuspend(action.suspend), MERGE, dryRun)
      is WriteAction.RunCronJob -> {
        checkTxt(action.job.isNotEmpty()) { txt(R.string.write_job_no_name) }
        val cronJob = get(ResourceTypes.forKind("CronJob")!!.path(action.namespace, action.name))
        send("POST", "/apis/batch/v1/namespaces/${action.namespace}/jobs", WorkloadWrites.jobFromCronJob(cronJob, action.job), JSON, dryRun)
      }
      is WriteAction.Rollback -> {
        val path = type(action.kind, Rollouts.KINDS).path(action.namespace, action.name)
        if (action.kind == "Deployment") {
          val replicaSet = get(ResourceTypes.forKind("ReplicaSet")!!.path(action.namespace, action.holder))
          send("PATCH", path, WorkloadWrites.rollback(get(path), replicaSet, action.revision), JSON_PATCH, dryRun)
        } else {
          val revision = get(WorkloadWrites.controllerRevisionPath(action.namespace, action.holder))
          send("PATCH", path, WorkloadWrites.revert(get(path), revision, action.revision), STRATEGIC_MERGE, dryRun)
        }
      }
      is WriteAction.RolloutPause -> send("PATCH", ResourceTypes.forKind("Deployment")!!.path(action.namespace, action.name), WorkloadWrites.pause(action.pause), MERGE, dryRun)
      is WriteAction.Edit -> {
        val before = get(action.path)
        patch(action.path, before, ObjectEdits.patch(before, action.edit, action.resourceVersion), dryRun, ObjectEdits::diff) { TxtException(ObjectEdits.CONFLICT, it) }
      }
      is WriteAction.EditYaml -> {
        val before = get(action.path)
        patch(action.path, before, YamlEdit.patch(before, action.base, action.edited), dryRun, YamlEdit::diff) { ObjectChangedException() }
      }
      // Validated strictly, as kubectl creates: a field the kind does not have is refused, not dropped.
      is WriteAction.Create -> {
        val answer = exchange("POST", action.path, YamlCreate.body(action.obj), JSON, dryRun, strict = true)
        val created = runCatching { KubeClient.json.decodeFromString(JsonObject.serializer(), answer) }.getOrNull()?.let { ((it["metadata"] as? JsonObject)?.get("name") as? JsonPrimitive)?.content }
        Sent("POST", action.path, YamlCreate.shown(action.obj), created = created)
      }
    }

  /**
   * Sets the replicas of the scale subresource at [path] to [to], only while they are [from]:
   * the count is read live first, and the change is held to the version read, so a count an
   * autoscaler or another person changed in between is never overwritten. A change refused
   * only because the status moved (a pod got ready) is sent again on a new read, a few times.
   */
  private suspend fun scale(path: String, from: Int, to: Int, dryRun: Boolean): Sent {
    repeat(SCALE_TRIES) {
      val live = get(path)
      val replicas = WorkloadWrites.scaleReplicas(live)
      if (replicas != from) throw ScaleMovedException(replicas, from)
      val body = WorkloadWrites.scale(version(live), to)
      try {
        return send("PATCH", path, body, MERGE, dryRun)
      } catch (e: KubeApiException) {
        if (e.code != CONFLICT) throw e
      }
    }
    val replicas = WorkloadWrites.scaleReplicas(get(path))
    throw if (replicas != from) ScaleMovedException(replicas, from) else TxtException(txt(R.string.write_scale_kept_moving))
  }

  /**
   * Sends [patch], built from [before], the object read right before, and gives the request with
   * the object as the API server answered it against [before] ([diff]). The patch is held to the
   * version of [before]: when the object changed between that read and the patch, [changed] says
   * so in place of the API server's refusal.
   */
  private suspend fun patch(path: String, before: JsonObject, patch: ObjectEdits.Patch, dryRun: Boolean, diff: (JsonObject, JsonObject) -> List<DiffLine>, changed: (KubeApiException) -> Exception): Sent {
    val answer =
      try {
        // A JSON Patch names fields one by one: one the kind does not have is refused, as kubectl does, where the API server would drop it with a warning.
        exchange("PATCH", path, patch.body, if (patch.json) JSON_PATCH else if (patch.strategic) STRATEGIC_MERGE else MERGE, dryRun, strict = patch.json)
      } catch (e: KubeApiException) {
        throw if (e.code == CONFLICT || (patch.json && e.code == UNPROCESSABLE && moved(path, before))) changed(e) else e
      }
    val lines = withContext(Dispatchers.Default) { diff(before, KubeClient.json.decodeFromString(JsonObject.serializer(), answer)) }
    return Sent("PATCH", path, patch.shown, lines)
  }

  /**
   * Whether the object at [path] is at another version than [before]. A JSON Patch whose `test`
   * fails is answered 422 without a reason, as one the API server finds invalid is: the object
   * is read again to tell them apart.
   */
  private suspend fun moved(path: String, before: JsonObject): Boolean = runCatching { version(get(path)) != version(before) }.getOrDefault(false)

  private fun version(obj: JsonObject) = ((obj["metadata"] as? JsonObject)?.get("resourceVersion") as? JsonPrimitive)?.content

  /**
   * Sends [request] as it is to a service behind the API server's proxy: a service has no dry
   * run and knows no field manager.
   */
  suspend fun toService(request: Sent): Sent =
    withContext(Dispatchers.IO) {
      val call = Request.Builder().url(server + request.path).header("Accept", "application/json").method(request.method, OnceBody.of(request.method, request.body, JSON)).build()
      http.newCall(call).execute().use { response -> if (!response.isSuccessful) throw KubeApiException.from(response) }
      request
    }

  /** The object a patch is built from. */
  private suspend fun get(path: String): JsonObject =
    withContext(Dispatchers.IO) {
      http.newCall(Request.Builder().url(server + path).header("Accept", "application/json").build()).execute().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        KubeClient.json.decodeFromString(JsonObject.serializer(), response.body.string())
      }
    }

  private suspend fun kopiurVersion(versionOf: VersionOf, kind: String): String = KnownVersions.needed(kind, versionOf(KopiurPages.GROUP, kind))

  private suspend fun veleroVersion(versionOf: VersionOf, kind: String): String = KnownVersions.needed(kind, versionOf(VeleroPages.GROUP, kind))

  private suspend fun argoVersion(versionOf: VersionOf): String = KnownVersions.needed("Application", versionOf(KnownVersions.ARGO, "Application"))

  /**
   * Refuses an operation on [app] while its project's sync windows hold manual syncs ([IntegrationWrites.argoWindow]).
   * Gives what to say when these credentials cannot read the project: whether a window holds the operation is then unknown.
   */
  private suspend fun argoWindow(app: JsonObject, namespace: String, versionOf: VersionOf): Txt? {
    val unknown = txt(R.string.write_argo_window_unknown)
    val version = versionOf(KnownVersions.ARGO, ArgoProjects.KIND) ?: return unknown
    val name = IntegrationWrites.argoProject(app)
    val project =
      try {
        // The project lives in Argo CD's namespace, which may not be the app's: it is looked up by name.
        ArgoProjects.pick(get(ArgoProjects.namedPath(version, name)), name, namespace)
      } catch (e: KubeApiException) {
        // Credentials for one namespace may still read it there.
        try {
          get(ArgoProjects.path(version, namespace, name))
        } catch (e: KubeApiException) {
          return unknown
        }
      } ?: return null
    IntegrationWrites.argoWindow(app, project, Instant.now())
    return null
  }

  /** Where [kind] is served, when it is one of [taking], the kinds that take the change. */
  private fun type(kind: String, taking: Set<String>): ResourceType {
    checkTxt(kind in taking) { txt(R.string.write_kind_not_restartable, kind) }
    return ResourceTypes.forKind(kind)!!
  }

  private suspend fun send(method: String, path: String, body: String?, contentType: String?, dryRun: Boolean): Sent {
    exchange(method, path, body, contentType, dryRun)
    return Sent(method, path, body)
  }

  /** Sends a change, or has it checked, and gives the API server's answer: the object as the change leaves it. */
  private suspend fun exchange(method: String, path: String, body: String?, contentType: String?, dryRun: Boolean, strict: Boolean = false): String =
    withContext(Dispatchers.IO) {
      val query = buildString {
        append("?fieldManager=lookout")
        if (dryRun) append("&dryRun=All")
        if (strict) append("&fieldValidation=Strict")
      }
      val requestBody = OnceBody.of(method, body, contentType)
      val request = Request.Builder().url(server + path + query).header("Accept", "application/json").method(method, requestBody).build()
      http.newCall(request).execute().use { response -> if (response.isSuccessful) response.body.string() else throw KubeApiException.from(response) }
    }

  companion object {
    val RESTARTABLE = setOf("Deployment", "StatefulSet", "DaemonSet")

    /** The kinds with a replica count of their own; a ReplicaSet only when no Deployment owns it. */
    val SCALABLE = setOf("Deployment", "StatefulSet", "ReplicaSet")
    private const val STRATEGIC_MERGE = "application/strategic-merge-patch+json"
    private const val MERGE = "application/merge-patch+json"
    private const val JSON_PATCH = "application/json-patch+json"
    private const val JSON = "application/json"
    private const val CONFLICT = 409
    private const val UNPROCESSABLE = 422

    /** How many times a scale is sent while only the status of its workload moves under it. */
    private const val SCALE_TRIES = 3
  }
}
