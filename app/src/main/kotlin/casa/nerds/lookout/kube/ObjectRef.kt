package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Where the API serves one resource kind. */
data class ResourceType(val kind: String, val group: String, val version: String, val plural: String, val namespaced: Boolean) {
  fun path(namespace: String?, name: String): String {
    val prefix = if (group.isEmpty()) "/api/$version" else "/apis/$group/$version"
    return if (namespaced && namespace != null) "$prefix/namespaces/$namespace/$plural/$name" else "$prefix/$plural/$name"
  }
}

object ResourceTypes {
  private val builtIn =
    listOf(
      ResourceType("Pod", "", "v1", "pods", true),
      ResourceType("Service", "", "v1", "services", true),
      ResourceType("ConfigMap", "", "v1", "configmaps", true),
      ResourceType("Secret", "", "v1", "secrets", true),
      ResourceType("PersistentVolumeClaim", "", "v1", "persistentvolumeclaims", true),
      ResourceType("ServiceAccount", "", "v1", "serviceaccounts", true),
      ResourceType("Namespace", "", "v1", "namespaces", false),
      ResourceType("Node", "", "v1", "nodes", false),
      ResourceType("PersistentVolume", "", "v1", "persistentvolumes", false),
      ResourceType("Deployment", "apps", "v1", "deployments", true),
      ResourceType("StatefulSet", "apps", "v1", "statefulsets", true),
      ResourceType("DaemonSet", "apps", "v1", "daemonsets", true),
      ResourceType("ReplicaSet", "apps", "v1", "replicasets", true),
      ResourceType("Job", "batch", "v1", "jobs", true),
      ResourceType("CronJob", "batch", "v1", "cronjobs", true),
      ResourceType("Ingress", "networking.k8s.io", "v1", "ingresses", true),
      ResourceType("HTTPRoute", "gateway.networking.k8s.io", "v1", "httproutes", true),
    )

  private val byKind = builtIn.associateBy { it.kind }

  fun forKind(kind: String): ResourceType? = byKind[kind]

  /** The built-in kind [word] names, in any case or by its plural (`Pod`, `pod`, `pods`). */
  fun forWord(word: String): ResourceType? = word.lowercase().let { w -> builtIn.firstOrNull { it.kind.lowercase() == w || it.plural == w } }

  /** The kinds the search index covers. */
  val searchable: List<ResourceType> = builtIn.filter { it.kind != "ReplicaSet" && it.kind != "ServiceAccount" && it.kind != "PersistentVolume" }
}

/**
 * Renders JSON as YAML for reading. Secret values are replaced, never shown: its data, and the
 * copy of it `kubectl apply` leaves in an annotation.
 */
object YamlView {

  /** [redact] is off only for a Secret whose values the caller replaced already. */
  fun render(obj: JsonObject, redact: Boolean = true): String {
    val shown = if (redact && (obj["kind"] as? JsonPrimitive)?.contentOrNull == "Secret") redactSecret(obj) else obj
    return buildString { block(shown, 0) }.trimEnd() + "\n"
  }

  /** [obj] as YAML with every key and value as it is: for a tree that is no Kubernetes object (the values of a Helm release). */
  fun plain(obj: JsonObject): String = buildString { block(obj, 0, everyKey = true) }.trimEnd() + "\n"

  private fun redactSecret(obj: JsonObject) =
    JsonObject(
      withoutApplied(obj).mapValues { (key, value) ->
        if ((key == "data" || key == "stringData") && value is JsonObject) JsonObject(value.mapValues { JsonPrimitive(HIDDEN) }) else value
      }
    )

  /** [obj] with the manifest `kubectl apply` last sent, kept in an annotation, replaced by a word: a Secret's holds its values in clear. */
  fun withoutApplied(obj: JsonObject): JsonObject {
    val metadata = obj["metadata"] as? JsonObject ?: return obj
    val annotations = (metadata["annotations"] as? JsonObject)?.takeIf { LAST_APPLIED in it } ?: return obj
    return JsonObject(obj + ("metadata" to JsonObject(metadata + ("annotations" to JsonObject(annotations + (LAST_APPLIED to JsonPrimitive(HIDDEN)))))))
  }

  const val HIDDEN = "<hidden>"
  const val LAST_APPLIED = "kubectl.kubernetes.io/last-applied-configuration"

  private fun StringBuilder.block(element: JsonObject, indent: Int, everyKey: Boolean = false) {
    for ((key, value) in element) {
      if (key == "managedFields" && !everyKey) continue
      append(" ".repeat(indent)).append(key).append(':')
      value(value, indent, everyKey)
    }
  }

  private fun StringBuilder.value(value: JsonElement, indent: Int, everyKey: Boolean = false) {
    when (value) {
      is JsonObject ->
        if (value.isEmpty()) append(" {}\n")
        else {
          append('\n')
          block(value, indent + 2, everyKey)
        }
      is JsonArray ->
        if (value.isEmpty()) append(" []\n")
        else {
          append('\n')
          for (item in value) {
            append(" ".repeat(indent)).append("-")
            when (item) {
              is JsonObject -> {
                val text = buildString { block(item, indent + 2, everyKey) }
                append(' ').append(text.trimStart()).also { if (!text.endsWith('\n')) append('\n') }
              }
              else -> value(item, indent + 2, everyKey)
            }
          }
        }
      JsonNull -> append(" null\n")
      is JsonPrimitive -> append(' ').append(scalar(value)).append('\n')
    }
  }

  private fun scalar(p: JsonPrimitive): String {
    if (!p.isString) return p.content
    val s = p.content
    val plain = s.isNotEmpty() && s.none { it in ":#{}[]&*!|>'\"%@`\n" } && s.trim() == s && s !in setOf("true", "false", "null", "yes", "no") && s.toDoubleOrNull() == null
    return if (plain) s else "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
  }
}
