package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The changes Lookout makes to nodes and CronJobs, each as kubectl sends it: cordon and
 * uncordon, `create job --from=cronjob/x`. Bodies are built here, apart from the sending, so they
 * can be read and tested.
 */
object WorkloadWrites {

  /** What a person can do to the built-in object of [kind] in [group], given its state. */
  fun actions(group: String, kind: String, obj: JsonObject): List<WriteAction> {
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
    val template = cronJob.at("spec", "jobTemplate") as? JsonObject ?: error("This CronJob has no job template")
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
              put("name", cronJob.at("metadata", "name") ?: error("This CronJob has no name"))
              put("uid", cronJob.at("metadata", "uid") ?: error("This CronJob has no uid"))
              put("controller", true)
              put("blockOwnerDeletion", true)
            }
          )
        }
      }
      put("spec", template["spec"] ?: error("This CronJob has no job template"))
    }.toString()
  }

  private const val NAME_MAX = 63

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
}
