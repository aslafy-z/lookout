package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.TxtException
import java.io.IOException
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request

/** A change the user asked for, described so the confirmation sheet can name it. */
sealed interface WriteAction {
  val namespace: String
  val name: String

  /**
   * Makes the pods of a workload again; [turns] says which and how many at a time ([PodTurns]), and
   * [kept] that they may start from the build a machine already holds ([ImageKept]).
   */
  data class Restart(val kind: String, override val namespace: String, override val name: String, val turns: Txt? = null, val kept: Txt? = null) : WriteAction

  /**
   * Sets the replicas of a workload from [from] to [to]. [autoscaler] names the
   * HorizontalPodAutoscaler that sets them, when one does: it puts its own count back at its next
   * sync, and the sheet says so.
   */
  data class Scale(val kind: String, override val namespace: String, override val name: String, val from: Int, val to: Int, val autoscaler: AutoscalerHold? = null) : WriteAction

  /** Sets the range of the HorizontalPodAutoscaler [name] from [fromMin] to [fromMax] to [min] to [max]. */
  data class AutoscalerRange(override val namespace: String, override val name: String, val fromMin: Int, val fromMax: Int, val min: Int, val max: Int, val floor: Int = 1) : WriteAction {
    /** The range of [hold] as it is, to change it. */
    constructor(namespace: String, hold: AutoscalerHold) : this(namespace, hold.name, hold.min, hold.max, hold.min, hold.max, hold.floor)
  }

  /**
   * Deletes the object at [path], a [kind] of [group], and only the one the page read as [uid].
   * What it owns goes after it, in the background, as kubectl deletes. [after] is what follows
   * the delete of a pod. [force] is for a pod past its grace period: the API server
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
    val after: PodAfter = PodAfter.BARE,
  ) : WriteAction

  /** Deleting a node shell pod Lookout created; any other pod is refused, see [KubeNodeShell.deleteOptions]. Sent only with a fresh unlock. */
  data class DeleteNodeShell(override val namespace: String, override val name: String) : WriteAction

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
   * Takes a workload of [kind] (a Deployment, a StatefulSet or a DaemonSet) from revision [from]
   * back to [revision], running [images] and kept by [holder]: a ReplicaSet of a Deployment, a
   * ControllerRevision of the others. [history] are the revisions it can go back to, newest first,
   * for the sheet to pick from; [turns] as for a [Restart].
   */
  data class Rollback(
    override val namespace: String,
    override val name: String,
    val holder: String,
    val from: Long,
    val revision: Long,
    val images: List<String>,
    val kind: String = "Deployment",
    val history: List<RollbackTarget> = emptyList(),
    val turns: Txt? = null,
  ) : WriteAction

  /** Holds the rollout of a Deployment where it is, or lets it go on (`spec.paused`). */
  data class RolloutPause(override val namespace: String, override val name: String, val pause: Boolean) : WriteAction

  /**
   * One targeted [edit] of the object at [path]. It is refused when what it changes is not what
   * the page read any more, whose [ObjectEdits.mark] is [held]: a status that moved or a change
   * elsewhere in the object is no conflict. [turns] as for a [Restart], when it reaches the pods.
   */
  data class Edit(
    val path: String,
    override val namespace: String,
    override val name: String,
    val held: String,
    val edit: ObjectEdit,
    val turns: Txt? = null,
  ) : WriteAction {
    /** Whether it changes what the containers of a running pod get. A pod takes nothing else of its `spec`, and this through its `resize`. */
    val resizes: Boolean
      get() = edit is ObjectEdit.Resources && path.startsWith("/api/v1/") && path.substringBeforeLast('/').endsWith("/pods")
  }

  /**
   * The object at [path] changed into [edited], written as YAML from [base]: both without the
   * fields the API server owns ([YamlEdit.clean]). Only what differs is sent, and it is refused
   * if what can be edited of the object is not [base] any more. [turns] as for a [Restart], when
   * the pod template changes.
   */
  data class EditYaml(val path: String, override val namespace: String, override val name: String, val base: JsonObject, val edited: JsonObject, val turns: Txt? = null) : WriteAction {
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
 * checked of the change and may still hold it, or what it leads to that the API server does not refuse, its own warnings included. [ahead] are the requests that go before it.
 * [body] is the one sent, [raw], without the credentials it holds.
 */
data class Sent(val method: String, val path: String, private val raw: String?, val diff: List<DiffLine>? = null, val created: String? = null, val stays: List<String>? = null, val caution: Txt? = null, val ahead: List<Sent> = emptyList()) {
  val body: String? = raw?.let(NamedCredentials::hidden)
}

/**
 * The calls that change the objects of a cluster. Each one can run as a server-side dry run
 * first, and every change carries the field manager "lookout" so it shows up as such. What a
 * command does inside a container goes through [KubeExec], which has no dry run.
 */
class KubeWrites(private val server: String, private val http: OkHttpClient) {

  /** Sends [action]. An object of an integration kind is written at the version [versionOf] gives, the one its designed code knows. */
  suspend fun apply(action: WriteAction, dryRun: Boolean, versionOf: VersionOf = { g, k -> KnownVersions.of(g, k)?.versions?.first() }): Sent {
    val heard = WriteWarnings.Heard()
    val sent = withContext(heard) { change(action, dryRun, versionOf) }
    return if (dryRun) sent.copy(caution = joined("\n", sent.caution, WriteWarnings.told(action, heard.said.toList()))) else sent
  }

  private suspend fun change(action: WriteAction, dryRun: Boolean, versionOf: VersionOf): Sent =
    when (action) {
      is WriteAction.Restart -> {
        val type = type(action.kind, RESTARTABLE)
        val deployment = if (action.kind == "Deployment") get(type.path(action.namespace, action.name)) else null
        // A paused Deployment takes the change and replaces no pod until it is resumed: refused, as kubectl refuses it.
        if (deployment != null) WorkloadWrites.checkRestart(deployment)
        // What `kubectl rollout restart` does: a new pod template annotation starts a rollout.
        val body = """{"spec":{"template":{"metadata":{"annotations":{"kubectl.kubernetes.io/restartedAt":"${Instant.now()}"}}}}}"""
        val sent = send("PATCH", type.path(action.namespace, action.name), body, STRATEGIC_MERGE, dryRun)
        if (dryRun && deployment != null) sent.copy(caution = rolloutRoom(action.namespace, deployment, deployment.at("spec", "template", "spec"))) else sent
      }
      is WriteAction.Scale -> {
        val path = type(action.kind, SCALABLE).path(action.namespace, action.name)
        // A ReplicaSet a Deployment owns is scaled by it: a count set here would be put back at once.
        if (action.kind == "ReplicaSet") checkTxt(WorkloadWrites.controller(get(path)) == null) { txt(R.string.write_scale_owned) }
        val sent = scale("$path/scale", action.from, action.to, dryRun)
        when {
          !dryRun -> sent
          action.to > action.from -> sent.copy(caution = scaleRoom(action.namespace, path, action.from, action.to))
          else ->
            sent.copy(
              caution =
                joined(
                  "\n",
                  if (action.to == 0 && action.from > 0) stopped(action.namespace, action.kind, path) else null,
                  if (action.kind == "StatefulSet") dropped(path, action.from, action.to) else null,
                )
            )
        }
      }
      is WriteAction.AutoscalerRange -> {
        checkTxt(action.max >= 1 && action.min in action.floor..action.max) { txt(R.string.write_range_invalid, action.floor) }
        val path = ResourceTypes.forKind("HorizontalPodAutoscaler")!!.path(action.namespace, action.name)
        val sent = send("PATCH", path, """{"spec":{"minReplicas":${action.min},"maxReplicas":${action.max}}}""", MERGE, dryRun)
        if (dryRun && (action.min < action.fromMin || action.max < action.fromMax)) sent.copy(caution = dropped(path, action)) else sent
      }
      // The dry run is asked for in the options too; the request shown is the one that deletes.
      is WriteAction.Delete -> {
        val answer = exchange("DELETE", action.path, Deletes.options(action.uid, action.force, dryRun), JSON, dryRun)
        val gone = runCatching { KubeClient.json.decodeFromString(JsonObject.serializer(), answer) }.getOrNull()
        val sent = Sent("DELETE", action.path, Deletes.options(action.uid, action.force), stays = gone?.let(Deletes::stays))
        if (dryRun && !action.force && gone != null && action.after == PodAfter.TRY) sent.copy(caution = lastTry(action.namespace, gone)) else sent
      }
      is WriteAction.DeleteNodeShell -> {
        val path = ResourceTypes.forKind("Pod")!!.path(action.namespace, action.name)
        val pod = get(path)
        // The dry run is asked for in the options too; the request shown is the one that deletes.
        send("DELETE", path, KubeNodeShell.deleteOptions(pod, dryRun), JSON, dryRun).copy(raw = KubeNodeShell.deleteOptions(pod))
      }
      is ModuleWrite -> action.send(Calls(dryRun, versionOf))
      is WriteAction.Cordon -> send("PATCH", ResourceTypes.forKind("Node")!!.path(null, action.name), WorkloadWrites.cordon(action.cordon), MERGE, dryRun)
      // The dry run is asked for in the delete options too; the request shown is the one that evicts.
      is WriteAction.Evict ->
        send("POST", Drain.evictionPath(action.namespace, action.name), Drain.eviction(action.namespace, action.name, action.uid, dryRun), JSON, dryRun)
          .copy(raw = Drain.eviction(action.namespace, action.name, action.uid))
      is WriteAction.CronSuspend -> {
        val path = ResourceTypes.forKind("CronJob")!!.path(action.namespace, action.name)
        val sent = send("PATCH", path, WorkloadWrites.cronSuspend(action.suspend), MERGE, dryRun)
        if (dryRun && !action.suspend && MissedRuns.atResume(get(path), Instant.now())) sent.copy(caution = txt(R.string.write_cron_resume_due)) else sent
      }
      is WriteAction.RunCronJob -> {
        checkTxt(action.job.isNotEmpty()) { txt(R.string.write_job_no_name) }
        val cronJob = get(ResourceTypes.forKind("CronJob")!!.path(action.namespace, action.name))
        val sent = send("POST", "/apis/batch/v1/namespaces/${action.namespace}/jobs", WorkloadWrites.jobFromCronJob(cronJob, action.job), JSON, dryRun)
        val job = cronJob.at("spec", "jobTemplate", "spec")
        if (dryRun) sent.copy(caution = joined("\n", WorkloadWrites.beside(cronJob), QuotaRoom.added(quotas(action.namespace), job.at("template", "spec"), QuotaRoom.atOnce(job)))) else sent
      }
      is WriteAction.Rollback -> {
        val path = type(action.kind, Rollouts.KINDS).path(action.namespace, action.name)
        if (action.kind == "Deployment") {
          val replicaSet = get(ResourceTypes.forKind("ReplicaSet")!!.path(action.namespace, action.holder))
          val now = get(path)
          rollBack(path, now, WorkloadWrites.rollback(now, replicaSet, action.revision), JSON_PATCH, dryRun).let {
            if (dryRun) it.copy(caution = joined("\n", lacking(action.namespace, now, replicaSet), rolledBack(action.namespace, now, replicaSet))) else it
          }
        } else {
          val revision = get(WorkloadWrites.controllerRevisionPath(action.namespace, action.holder))
          val now = get(path)
          rollBack(path, now, WorkloadWrites.revert(now, revision, action.revision), STRATEGIC_MERGE, dryRun).let { if (dryRun) it.copy(caution = joined("\n", lacking(action.namespace, now, revision["data"] as? JsonObject), bounds(action.namespace, revision.at("data", "spec", "template", "spec")))) else it }
        }
      }
      is WriteAction.RolloutPause -> send("PATCH", ResourceTypes.forKind("Deployment")!!.path(action.namespace, action.name), WorkloadWrites.pause(action.pause), MERGE, dryRun)
      is WriteAction.Edit ->
        onLatest(action.path) { before ->
          if (ObjectEdits.mark(before, action.edit) != action.held) throw TxtException(ObjectEdits.CONFLICT)
          val to = if (action.resizes) "${action.path}/resize" else action.path
          val sent = patch(to, before, ObjectEdits.patch(before, action.edit), dryRun, ObjectEdits::diff) { TxtException(ObjectEdits.CONFLICT, it) }
          if (dryRun) sent.copy(caution = joined("\n", sent.caution, ObjectEdits.restart(before, action.edit))) else sent
        }
      is WriteAction.EditYaml -> onLatest(action.path) { before -> patch(action.path, before, YamlEdit.patch(before, action.base, action.edited), dryRun, YamlEdit::diff) { ObjectChangedException() } }
      // Validated strictly, as kubectl creates: a field the kind does not have is refused, not dropped.
      is WriteAction.Create -> {
        val answer = exchange("POST", action.path, YamlCreate.body(action.obj), JSON, dryRun, strict = true)
        val created = runCatching { KubeClient.json.decodeFromString(JsonObject.serializer(), answer) }.getOrNull()?.let { ((it["metadata"] as? JsonObject)?.get("name") as? JsonPrimitive)?.content }
        Sent("POST", action.path, YamlCreate.shown(action.obj), created = created, caution = if (dryRun) shared(action) else null)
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
   * What [edit] sends for the object at [path] as it is now. When the object moved between that
   * read and the patch, it runs again on a new read, a few times: the status of an app that starts
   * or fails moves often. [edit] refuses an object where somebody else changed the same thing.
   */
  private suspend fun onLatest(path: String, edit: suspend (JsonObject) -> Sent): Sent {
    repeat(MOVES - 1) {
      try {
        return edit(get(path))
      } catch (_: MovedException) {
        // Nothing was changed: it is read again.
      }
    }
    return try {
      edit(get(path))
    } catch (e: MovedException) {
      throw e.said
    }
  }

  /** The object of a patch was at a later version when it landed; [said] is what to tell of it. */
  private class MovedException(val said: Exception) : Exception(said)

  /**
   * Sends [patch], built from [before], the object read right before, and gives the request with
   * the object as the API server answered it against [before] ([diff]). The patch is held to the
   * version of [before]: when the object changed between that read and the patch, it ends with a
   * [MovedException], which holds what [changed] says of it.
   */
  private suspend fun patch(path: String, before: JsonObject, patch: ObjectEdits.Patch, dryRun: Boolean, diff: (JsonObject, JsonObject) -> List<DiffLine>, changed: (KubeApiException) -> Exception): Sent {
    val answer =
      try {
        // A JSON Patch names fields one by one: one the kind does not have is refused, as kubectl does, where the API server would drop it with a warning.
        exchange("PATCH", path, patch.body, if (patch.json) JSON_PATCH else if (patch.strategic) STRATEGIC_MERGE else MERGE, dryRun, strict = patch.json)
      } catch (e: KubeApiException) {
        throw if (e.code == CONFLICT || (patch.json && e.code == UNPROCESSABLE && moved(path, before))) MovedException(changed(e)) else e
      }
    val after = withContext(Dispatchers.Default) { KubeClient.json.decodeFromString(JsonObject.serializer(), answer) }
    val lines = withContext(Dispatchers.Default) { diff(before, after) }
    return Sent("PATCH", path, patch.shown, lines, caution = if (dryRun) joined("\n", dropped(after, QuotaRoom.replicas(before), QuotaRoom.replicas(after)), editBounds(before, after) ?: editRoom(before, after)) else null)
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
      val call = Request.Builder().url(ApiPath.url(server, request.path)).header("Accept", "application/json").method(request.method, OnceBody.of(request.method, request.body, JSON)).build()
      http.newCall(call).execute().use { response -> if (!response.isSuccessful) throw KubeApiException.from(response) }
      request
    }

  /** The object a patch is built from. */
  /**
   * What the pods of an earlier revision need and the cluster has no more, which no dry run tells: a ConfigMap
   * named by its content is pruned once nothing deployed names it. Only what the pod template of [then] names
   * and that of the workload [now] does not is asked for, and what may not be read is not told.
   */
  private suspend fun lacking(namespace: String, now: JsonObject, then: JsonObject?): Txt? {
    fun needed(of: JsonObject?) = TemplateRefs.needed(of?.at("spec", "template", "spec") as? JsonObject, namespace)
    val gone = coroutineScope { (needed(then) - needed(now).toSet()).map { ref -> async { ref.takeIf { missing(ResourceTypes.forKind(it.kind)!!.path(namespace, it.name)) } } }.awaitAll().filterNotNull() }
    return if (gone.isEmpty()) null else plural(R.plurals.write_rollback_lacks, gone.size, gone.joinToString { "${it.kind} ${it.name}" })
  }

  /** The ResourceQuotas of [namespace]. */
  private suspend fun quotas(namespace: String): List<JsonObject> = listed(namespace, "resourcequotas")

  /** The [kinds] of [namespace]; none when they cannot be read, as they only add to what a dry run tells. */
  private suspend fun listed(namespace: String, kinds: String): List<JsonObject> =
    try {
      get("/api/v1/namespaces/$namespace/$kinds").list("items").mapNotNull { it as? JsonObject }
    } catch (_: IOException) {
      emptyList()
    }

  /**
   * That Services of its namespace send traffic to the pods [action] makes, as they carry the labels
   * these select, where other pods run behind them already: those of the object it was copied from.
   */
  private suspend fun shared(action: WriteAction.Create): Txt? {
    val labels = Services.podLabels(action.obj, action.kind).ifEmpty { return null }
    val beside =
      listed(action.namespace, "services")
        .filter { Services.picks(it, labels) }
        .groupBy { ForwardPorts.selector(it) }
        .filterKeys { it != null && listed(action.namespace, "pods?limit=1&fieldSelector=status.phase%3DRunning&labelSelector=" + URLEncoder.encode(it, "UTF-8")).isNotEmpty() }
        .values
        .flatten()
        .mapNotNull { it.text("metadata", "name") }
        .sorted()
    return if (beside.isEmpty()) null else plural(R.plurals.create_shares_traffic, beside.size, beside.joinToString())
  }

  /** That the workload of [kind] at [path] has no pod left, with the Services of [namespace] that then lead to none. */
  private suspend fun stopped(namespace: String, kind: String, path: String): Txt {
    val services = silenced(namespace, kind, path)
    return if (services.isEmpty()) txt(R.string.write_scale_none) else plural(R.plurals.write_scale_silent, services.size, services.joinToString())
  }

  /** The Services of [namespace] that lead to the pods of the workload at [path] alone; none when that cannot be told. */
  private suspend fun silenced(namespace: String, kind: String, path: String): List<String> {
    val workload =
      try {
        get(path)
      } catch (_: IOException) {
        return emptyList()
      }
    val selector = workload.at("spec", "selector")
    val own = (selector.at("matchLabels") as? JsonObject).orEmpty().mapValues { (_, value) -> value.text().orEmpty() }
    // What the expressions of a selector leave out has no selector of its own to ask for.
    if (own.isEmpty() || selector.list("matchExpressions").isNotEmpty()) return emptyList()
    val labels = Services.podLabels(workload, kind)
    return listed(namespace, "services").filter { Services.picks(it, labels) && !leadsElsewhere(namespace, Services.selector(it), own) }.mapNotNull { it.text("metadata", "name") }.sorted()
  }

  /** Whether a Service of [selector] leads to a pod that runs and lacks one of the labels [own]; true when the pods cannot be read. */
  private suspend fun leadsElsewhere(namespace: String, selector: Map<String, String>, own: Map<String, String>): Boolean {
    val picked = selector.map { (key, value) -> "$key=$value" }
    return own.any { (key, value) ->
      // The Service asks for that label too: it picks no pod without it.
      if (selector[key] == value) return@any false
      val query = (picked + "$key!=$value").joinToString(",")
      try {
        get("/api/v1/namespaces/$namespace/pods?limit=1&fieldSelector=status.phase%3DRunning&labelSelector=" + URLEncoder.encode(query, "UTF-8")).list("items").isNotEmpty()
      } catch (_: IOException) {
        true
      }
    }
  }

  /** What the quotas of [namespace] have no room for when the workload at [path] goes [from] so many pods [to] more, those it is still short of included. */
  private suspend fun scaleRoom(namespace: String, path: String, from: Int, to: Int): Txt? {
    val quotas = quotas(namespace).ifEmpty { return null }
    val workload =
      try {
        get(path)
      } catch (_: IOException) {
        return null
      }
    return QuotaRoom.added(quotas, workload.at("spec", "template", "spec"), to - made(workload, from))
  }

  /** That the Job of [pod] fails once it is deleted, as it has no try left for another. */
  private suspend fun lastTry(namespace: String, pod: JsonObject): Txt? {
    val owner = pod.list("metadata", "ownerReferences").firstOrNull { it.text("kind") == "Job" }?.text("name") ?: return null
    val job =
      try {
        get(ResourceTypes.forKind("Job")!!.path(namespace, owner))
      } catch (_: IOException) {
        return null
      }
    return if (JobRules.lastTry(job)) txt(R.string.write_delete_pod_last_try) else null
  }

  /** What goes with the replicas the StatefulSet at [path] stops, scaled [from] so many [to] fewer; null when nothing does. */
  private suspend fun dropped(path: String, from: Int, to: Int): Txt? {
    val set =
      try {
        get(path)
      } catch (_: IOException) {
        return null
      }
    return dropped(set, from, to)
  }

  /**
   * What goes with the replicas the autoscaler at [path] stops once [range] is set, when it scales a
   * StatefulSet: those above a lower maximum at once, those above a lower minimum when its metrics
   * ask for fewer, unless its behavior keeps it from scaling down. Null when nothing does.
   */
  private suspend fun dropped(path: String, range: WriteAction.AutoscalerRange): Txt? {
    val autoscaler =
      try {
        get(path)
      } catch (_: IOException) {
        return null
      }
    val target = autoscaler.at("spec", "scaleTargetRef")
    if (target.text("kind") != "StatefulSet" || target.text("apiVersion")?.startsWith("apps/") != true) return null
    val set =
      try {
        get(ResourceTypes.forKind("StatefulSet")!!.path(range.namespace, target.text("name").orEmpty()))
      } catch (_: IOException) {
        return null
      }
    val runs = set.text("spec", "replicas")?.toIntOrNull() ?: 1
    val atOnce = if (range.max < runs) dropped(set, runs, range.max) else null
    val kept = minOf(runs, range.max, autoscaler.text("spec", "minReplicas")?.toIntOrNull() ?: 1)
    if (range.min >= kept || autoscaler.text("spec", "behavior", "scaleDown", "selectPolicy") == "Disabled") return atOnce
    val claims = SetClaims.dropped(set, kept, range.min).ifEmpty { return atOnce }
    return joined("\n", atOnce, joined(" ", txt(R.string.write_range_claims, range.min), dataOf(claims) { txt(R.string.write_range_claims_lost) }))
  }

  /** That the claims of the replicas [set] stops are deleted, and what becomes of the data on their volumes. */
  private suspend fun dropped(set: JsonObject, from: Int, to: Int): Txt? {
    val claims = SetClaims.dropped(set, from, to).ifEmpty { return null }
    return joined(" ", plural(R.plurals.write_scale_claims, claims.size, claims.size), dataOf(claims) { plural(R.plurals.delete_volumes_lost, it, it) })
  }

  /** What becomes of the data of [claims] once they are deleted, in the words of [lost] for so many volumes that go with them; null when they have none. */
  private suspend fun dataOf(claims: Set<Pair<String, String>>, lost: (Int) -> Txt): Txt? {
    val volumes =
      try {
        Deletes.volumes(get("/api/v1/persistentvolumes"), claims)
      } catch (_: IOException) {
        VolumesGone(unread = true)
      }
    return when {
      volumes == null -> null
      volumes.unread -> txt(R.string.write_scale_claims_unread)
      volumes.lost > 0 -> lost(volumes.lost)
      else -> txt(R.string.write_scale_claims_kept)
    }
  }

  /** How many of the [wanted] pods of [workload] there are. */
  private fun made(workload: JsonObject, wanted: Int): Int = minOf(wanted, workload.text("status", "replicas")?.toIntOrNull() ?: 0)

  /** That a rollout of [deployment] to pods of [podSpec] waits for room in the quotas of [namespace]; null when it goes on. */
  private suspend fun rolloutRoom(namespace: String, deployment: JsonObject, podSpec: JsonElement?): Txt? =
    if (QuotaRoom.startsFirst(deployment)) QuotaRoom.rollout(quotas(namespace), podSpec) else null

  /** Why a LimitRange of [namespace] refuses the pods of [podSpec]; null when none does. */
  private suspend fun bounds(namespace: String, podSpec: JsonElement?): Txt? = LimitBounds.refusal(listed(namespace, "limitranges"), podSpec)

  /** Sends the patch [body] that takes the workload [now] at [path] back to a revision; its check has what that changes. */
  private suspend fun rollBack(path: String, now: JsonObject, body: String, contentType: String, dryRun: Boolean): Sent {
    val answer = exchange("PATCH", path, body, contentType, dryRun)
    if (!dryRun) return Sent("PATCH", path, body)
    return withContext(Dispatchers.Default) { Sent("PATCH", path, body, ObjectEdits.diff(now, KubeClient.json.decodeFromString(JsonObject.serializer(), answer))) }
  }

  /** What stops the Deployment [now] rolled back to the pods of [then]: a LimitRange that refuses them, else a quota that has no room for one. */
  private suspend fun rolledBack(namespace: String, now: JsonObject, then: JsonObject): Txt? {
    val spec = then.at("spec", "template", "spec")
    return bounds(namespace, spec) ?: rolloutRoom(namespace, now, spec)
  }

  /** Why a LimitRange refuses the pods of a workload edited from [before] to [after]; null when the edit leaves its pods as they are. */
  private suspend fun editBounds(before: JsonObject, after: JsonObject): Txt? {
    val kind = after.text("kind")
    val namespace = after.text("metadata", "namespace")
    if (kind == null || kind !in TEMPLATED || namespace == null) return null
    val spec = TemplateRefs.podSpec(after, kind)
    return if (spec == TemplateRefs.podSpec(before, kind)) null else bounds(namespace, spec)
  }

  /** The room there is for a workload edited from [before] to [after]: for the pods the edit adds, else for the rollout its new pod template starts. */
  private suspend fun editRoom(before: JsonObject, after: JsonObject): Txt? {
    val kind = after.text("kind")
    val namespace = after.text("metadata", "namespace")
    if (kind !in SCALABLE || namespace == null) return null
    val template = after.at("spec", "template")
    val wanted = QuotaRoom.replicas(after)
    val was = QuotaRoom.replicas(before)
    return when {
      wanted > was -> QuotaRoom.added(quotas(namespace), template.at("spec"), wanted - made(after, was))
      kind == "Deployment" && template != before.at("spec", "template") -> rolloutRoom(namespace, after, template.at("spec"))
      else -> null
    }
  }

  /** Whether the API server says that there is nothing at [path]: asked without what the object holds, which may be secret. */
  private suspend fun missing(path: String): Boolean =
    try {
      val _ = get(path, "application/json;as=PartialObjectMetadata;g=meta.k8s.io;v=v1,application/json")
      false
    } catch (e: KubeApiException) {
      e.code == NOT_FOUND
    } catch (_: IOException) {
      false
    }

  private suspend fun get(path: String, accept: String = "application/json"): JsonObject =
    withContext(Dispatchers.IO) {
      http.newCall(Request.Builder().url(ApiPath.url(server, path)).header("Accept", accept).build()).await().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        KubeClient.json.decodeFromString(JsonObject.serializer(), response.body.string())
      }
    }

  /** What the change of an integration is read and sent with. */
  private inner class Calls(private val dryRun: Boolean, override val versionOf: VersionOf) : WriteApi {
    override val checking: Boolean
      get() = dryRun

    override suspend fun get(path: String): JsonObject = this@KubeWrites.get(path)

    override suspend fun clusterNow(): Instant = ClusterClock.now(KubeClient(server, http))

    override suspend fun patch(path: String, body: String): Sent = send("PATCH", path, body, MERGE, dryRun)

    override suspend fun wouldBe(path: String, body: String): JsonObject = KubeClient.json.decodeFromString(JsonObject.serializer(), exchange("PATCH", path, body, MERGE, dryRun = true))

    override suspend fun create(path: String, body: String): Sent = send("POST", path, body, JSON, dryRun)

    override suspend fun until(path: String, atMost: Duration, late: Txt, ready: (JsonObject) -> Boolean): JsonObject? =
      if (dryRun) null
      else {
        // Why the last look told nothing; null when it was answered.
        var lost: IOException? = null
        withTimeoutOrNull(atMost.toMillis()) {
          var found: JsonObject? = null
          while (found == null) {
            try {
              found = get(path).takeIf(ready)
              lost = null
            } catch (e: IOException) {
              // Lost on the way, or turned away by a busy server: the next look may be answered.
              if (e is KubeApiException && e.code < 500 && e.code != BUSY) throw e
              lost = e
            }
            if (found == null) delay(LOOK_AGAIN)
          }
          found
        } ?: throw (lost ?: TxtException(late))
      }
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
      val request = Request.Builder().url(ApiPath.url(server, path + query)).header("Accept", "application/json").method(method, requestBody).build()
      val heard = currentCoroutineContext()[WriteWarnings.Heard]
      http.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        heard?.said?.let { it += WriteWarnings.of(response.headers("Warning")) }
        response.body.string()
      }
    }

  companion object {
    val RESTARTABLE = setOf("Deployment", "StatefulSet", "DaemonSet")

    /** The kinds with a replica count of their own; a ReplicaSet only when no Deployment owns it. */
    val SCALABLE = setOf("Deployment", "StatefulSet", "ReplicaSet")

    /** The kinds whose pod template can be edited. */
    private val TEMPLATED = RESTARTABLE + setOf("ReplicaSet", "CronJob")
    private const val STRATEGIC_MERGE = "application/strategic-merge-patch+json"
    private const val MERGE = "application/merge-patch+json"
    private const val JSON_PATCH = "application/json-patch+json"
    private const val JSON = "application/json"
    private const val NOT_FOUND = 404
    private const val CONFLICT = 409
    private const val UNPROCESSABLE = 422
    private const val BUSY = 429

    /** How often a change that waits for an object looks at it. */
    private const val LOOK_AGAIN = 1_000L

    /** How many times a scale is sent while only the status of its workload moves under it. */
    private const val SCALE_TRIES = 3

    /** How many times an edit is sent while its object moves under it. */
    private const val MOVES = 3
  }
}
