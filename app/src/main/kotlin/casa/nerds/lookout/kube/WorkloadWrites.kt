package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.refuse
import casa.nerds.lookout.text.checkTxt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * A revision a workload can go back to: what keeps it ([holder], a ReplicaSet of a Deployment or
 * a ControllerRevision of a StatefulSet or a DaemonSet), the images it runs and when it was
 * [created].
 */
data class RollbackTarget(val holder: String, val revision: Long, val images: List<String>, val created: String? = null)

/**
 * The changes Lookout makes to nodes, CronJobs and workloads, each as kubectl sends it: cordon
 * and uncordon, `create job --from=cronjob/x`, `rollout undo`, `rollout pause` and `resume`.
 * Bodies are built here, apart from the sending, so they can be read and tested.
 */
object WorkloadWrites {

  /**
   * What a person can do to the built-in object of [kind] in [group], given its state and, for a
   * workload that rolls out, its [revisions]: the ReplicaSets of a Deployment's namespace, the
   * ControllerRevisions of a StatefulSet's or a DaemonSet's.
   */
  fun actions(group: String, kind: String, obj: JsonObject, revisions: List<JsonObject> = emptyList()): List<WriteAction> {
    val name = obj.text("metadata", "name") ?: return emptyList()
    val namespace = obj.text("metadata", "namespace")
    return when {
      group == "" && kind == "Node" -> listOf(WriteAction.Cordon(name, cordon = obj.text("spec", "unschedulable") != "true"))
      namespace == null -> emptyList()
      group == "batch" && kind == "CronJob" ->
        listOf(
          WriteAction.RunCronJob(namespace, name, job = ""),
          WriteAction.CronSuspend(namespace, name, suspend = obj.text("spec", "suspend") != "true"),
        )
      group == "apps" && kind in Rollouts.KINDS ->
        listOfNotNull(
          history(kind, obj, revisions)?.let { (current, earlier) ->
            earlier.firstOrNull()?.let { WriteAction.Rollback(namespace, name, it.holder, current, images(obj.at("spec", "template")), it.revision, it.images, kind, earlier) }
          },
          WriteAction.RolloutPause(namespace, name, pause = obj.text("spec", "paused") != "true").takeIf { kind == "Deployment" },
        )
      else -> emptyList()
    }
  }

  /**
   * The patch of a scale subresource to [replicas], held to the [resourceVersion] of the scale
   * it was read from: the API server refuses it (409) when the workload changed since.
   */
  fun scale(resourceVersion: String?, replicas: Int): String =
    buildJsonObject {
      if (resourceVersion != null) putJsonObject("metadata") { put("resourceVersion", resourceVersion) }
      putJsonObject("spec") { put("replicas", replicas) }
    }.toString()

  /** The replicas a scale subresource says; it leaves the field out at 0. */
  fun scaleReplicas(scale: JsonObject): Int = (scale.at("spec", "replicas") as? JsonPrimitive)?.intOrNull ?: 0

  /** What `kubectl cordon` and `kubectl uncordon` change: uncordon removes the field. */
  fun cordon(cordon: Boolean): String = buildJsonObject { putJsonObject("spec") { put("unschedulable", if (cordon) JsonPrimitive(true) else JsonNull) } }.toString()

  /** A suspended CronJob starts no Job at its schedule; the ones running go on. */
  fun cronSuspend(suspend: Boolean): String = buildJsonObject { putJsonObject("spec") { put("suspend", suspend) } }.toString()

  /** The name of a Job started by hand at [epochSeconds]: the CronJob's name shortened so the whole fits a name. */
  fun jobName(cronJob: String, epochSeconds: Long): String {
    val suffix = "-manual-$epochSeconds"
    return cronJob.take(NAME_MAX - suffix.length).trimEnd('-', '.') + suffix
  }

  /**
   * The Job `kubectl create job --from=cronjob/x` creates from [cronJob]: its job template, marked
   * as started by hand and owned by the CronJob, so it shows in its history and goes with it.
   */
  fun jobFromCronJob(cronJob: JsonObject, name: String): String {
    val template = cronJob.at("spec", "jobTemplate") as? JsonObject ?: refuse(txt(R.string.write_cronjob_no_template))
    return buildJsonObject {
      put("apiVersion", "batch/v1")
      put("kind", "Job")
      putJsonObject("metadata") {
        put("name", name)
        cronJob.at("metadata", "namespace")?.let { put("namespace", it) }
        putJsonObject("annotations") {
          put("cronjob.kubernetes.io/instantiate", "manual")
          (template.at("metadata", "annotations") as? JsonObject)?.forEach { (k, v) -> put(k, v) }
        }
        template.at("metadata", "labels")?.let { put("labels", it) }
        putJsonArray("ownerReferences") {
          add(
            buildJsonObject {
              put("apiVersion", "batch/v1")
              put("kind", "CronJob")
              put("name", cronJob.at("metadata", "name") ?: refuse(txt(R.string.write_cronjob_no_name)))
              put("uid", cronJob.at("metadata", "uid") ?: refuse(txt(R.string.write_cronjob_no_uid)))
              put("controller", true)
              put("blockOwnerDeletion", true)
            }
          )
        }
      }
      put("spec", template["spec"] ?: refuse(txt(R.string.write_cronjob_no_template)))
    }.toString()
  }

  /** What `kubectl rollout pause` and `kubectl rollout resume` change: resume removes the field. */
  fun pause(pause: Boolean): String = buildJsonObject { putJsonObject("spec") { put("paused", if (pause) JsonPrimitive(true) else JsonNull) } }.toString()

  /** The object that controls [obj], as its owner references name it; null for one that stands alone. */
  fun controller(obj: JsonObject): Ref? {
    val owner = (obj.at("metadata", "ownerReferences") as? JsonArray).orEmpty().firstOrNull { it.text("controller") == "true" } ?: return null
    return Ref(owner.text("kind") ?: return null, obj.text("metadata", "namespace"), owner.text("name") ?: return null)
  }

  /** The revision [obj], a Deployment or one of its ReplicaSets, is at. */
  fun revision(obj: JsonObject): Long? = obj.text("metadata", "annotations", REVISION)?.toLongOrNull()

  /**
   * The revision [workload] of [kind] is at, and the earlier ones it can go back to, newest
   * first: those of the [holders] it owns, ReplicaSets for a Deployment and ControllerRevisions
   * for a StatefulSet or a DaemonSet. A Deployment names its revision; the others are at the
   * highest of theirs, the one their controller numbered last. Null when the revision cannot be
   * told.
   */
  fun history(kind: String, workload: JsonObject, holders: List<JsonObject>): Pair<Long, List<RollbackTarget>>? {
    val uid = workload.text("metadata", "uid") ?: return null
    val deployment = kind == "Deployment"
    val owned =
      holders
        .filter { h -> (h.at("metadata", "ownerReferences") as? JsonArray).orEmpty().any { it.text("uid") == uid } }
        .mapNotNull { h -> (if (deployment) revision(h) else h.text("revision")?.toLongOrNull())?.let { it to h } }
    val current = (if (deployment) revision(workload) else owned.maxOfOrNull { it.first }) ?: return null
    return current to
      owned
        .filter { it.first < current }
        .sortedByDescending { it.first }
        .mapNotNull { (revision, h) ->
          val template = if (deployment) h.at("spec", "template") else h.at("data", "spec", "template")
          h.text("metadata", "name")?.let { RollbackTarget(it, revision, images(template), h.text("metadata", "creationTimestamp")) }
        }
  }

  /**
   * Where `kubectl rollout undo` takes [deployment]: among the [replicaSets] it owns, the one
   * with the highest revision below its own. Null when it has no earlier revision.
   */
  fun rollbackTarget(deployment: JsonObject, replicaSets: List<JsonObject>): RollbackTarget? = history("Deployment", deployment, replicaSets)?.second?.firstOrNull()

  /** The images of a pod [template], init containers first, as the pod starts them. */
  fun images(template: JsonElement?): List<String> =
    listOf("initContainers", "containers").flatMap { part -> (template?.at("spec", part) as? JsonArray).orEmpty().mapNotNull { it.text("image") } }

  /** Refuses a restart of [deployment] while it is paused. */
  fun checkRestart(deployment: JsonObject) = checkTxt(deployment.text("spec", "paused") != "true") { txt(R.string.write_restart_paused) }

  /**
   * What `kubectl rollout undo` sends to take [deployment] back to [revision], held by
   * [replicaSet]: a JSON patch that replaces its whole pod template with the ReplicaSet's, less
   * the hash label the controller adds. Refused when the ReplicaSet is not that revision of this
   * Deployment any more, or while the Deployment is paused, as kubectl does.
   */
  fun rollback(deployment: JsonObject, replicaSet: JsonObject, revision: Long): String {
    checkTxt(deployment.text("spec", "paused") != "true") { txt(R.string.write_rollback_paused) }
    val uid = deployment.text("metadata", "uid")
    checkTxt(uid != null && (replicaSet.at("metadata", "ownerReferences") as? JsonArray).orEmpty().any { it.text("uid") == uid }) { txt(R.string.write_rollback_not_owned) }
    checkTxt(revision(replicaSet) == revision) { txt(R.string.write_rollback_revision_changed, revision) }
    val template = replicaSet.at("spec", "template") as? JsonObject ?: refuse(txt(R.string.write_rollback_no_template, revision))
    val metadata = (template["metadata"] as? JsonObject).orEmpty()
    val labels = (metadata["labels"] as? JsonObject).orEmpty()
    val restored = JsonObject(template + ("metadata" to JsonObject(metadata + ("labels" to JsonObject(labels - HASH)))))
    return buildJsonArray {
      add(
        buildJsonObject {
          put("op", "replace")
          put("path", "/spec/template")
          put("value", restored)
        }
      )
    }.toString()
  }

  /**
   * What `kubectl rollout undo` sends to take [workload], a StatefulSet or a DaemonSet, back to
   * [revision], kept by [controllerRevision]: the patch that revision holds, which replaces the
   * whole pod template. Refused when the ControllerRevision is not that revision of this
   * workload any more.
   */
  fun revert(workload: JsonObject, controllerRevision: JsonObject, revision: Long): String {
    val uid = workload.text("metadata", "uid")
    checkTxt(uid != null && (controllerRevision.at("metadata", "ownerReferences") as? JsonArray).orEmpty().any { it.text("uid") == uid }) { txt(R.string.write_revert_not_owned) }
    checkTxt(controllerRevision.text("revision")?.toLongOrNull() == revision) { txt(R.string.write_rollback_revision_changed, revision) }
    val data = controllerRevision["data"] as? JsonObject
    if (data?.at("spec", "template") !is JsonObject) refuse(txt(R.string.write_rollback_no_template, revision))
    return data.toString()
  }

  fun controllerRevisionPath(namespace: String, name: String) = "/apis/apps/v1/namespaces/$namespace/controllerrevisions/$name"

  const val REVISION = "deployment.kubernetes.io/revision"
  private const val HASH = "pod-template-hash"
  private const val NAME_MAX = 63

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
}
