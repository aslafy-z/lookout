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
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The revision a Deployment can go back to: the ReplicaSet that holds it and the images it runs. */
data class RollbackTarget(val replicaSet: String, val revision: Long, val images: List<String>)

/**
 * The changes Lookout makes to nodes, CronJobs and Deployments, each as kubectl sends it: cordon
 * and uncordon, `create job --from=cronjob/x`, `rollout undo`. Bodies are built here, apart from
 * the sending, so they can be read and tested.
 */
object WorkloadWrites {

  /** What a person can do to the built-in object of [kind] in [group], given its state and, for a Deployment, its [replicaSets]. */
  fun actions(group: String, kind: String, obj: JsonObject, replicaSets: List<JsonObject> = emptyList()): List<WriteAction> {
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
      group == "apps" && kind == "Deployment" -> {
        val current = revision(obj) ?: return emptyList()
        val target = rollbackTarget(obj, replicaSets) ?: return emptyList()
        listOf(WriteAction.Rollback(namespace, name, target.replicaSet, current, images(obj.at("spec", "template")), target.revision, target.images))
      }
      else -> emptyList()
    }
  }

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

  /** The revision [obj], a Deployment or one of its ReplicaSets, is at. */
  fun revision(obj: JsonObject): Long? = obj.text("metadata", "annotations", REVISION)?.toLongOrNull()

  /**
   * Where `kubectl rollout undo` takes [deployment]: among the [replicaSets] it owns, the one
   * with the highest revision below its own. Null when it has no earlier revision.
   */
  fun rollbackTarget(deployment: JsonObject, replicaSets: List<JsonObject>): RollbackTarget? {
    val current = revision(deployment) ?: return null
    val uid = deployment.text("metadata", "uid") ?: return null
    return replicaSets
      .filter { rs -> (rs.at("metadata", "ownerReferences") as? JsonArray).orEmpty().any { it.text("uid") == uid } }
      .mapNotNull { rs -> revision(rs)?.takeIf { it < current }?.let { it to rs } }
      .maxByOrNull { it.first }
      ?.let { (revision, rs) -> rs.text("metadata", "name")?.let { RollbackTarget(it, revision, images(rs.at("spec", "template"))) } }
  }

  /** The images of a pod [template], init containers first, as the pod starts them. */
  fun images(template: JsonElement?): List<String> =
    listOf("initContainers", "containers").flatMap { part -> (template?.at("spec", part) as? JsonArray).orEmpty().mapNotNull { it.text("image") } }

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
