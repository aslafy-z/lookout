package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.text.Logins
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Where the API serves one resource kind. */
data class ResourceType(val kind: String, val group: String, val version: String, val plural: String, val namespaced: Boolean) {
  fun path(namespace: String?, name: String): String {
    val list = listOfNotNull(if (group.isEmpty()) "api" else "apis", group.ifEmpty { null }, version) + (if (namespaced && namespace != null) listOf("namespaces", namespace) else emptyList()) + plural + name
    return list.joinToString("") { "/" + ApiPath.segment(it) }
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
      ResourceType("HorizontalPodAutoscaler", "autoscaling", "v2", "horizontalpodautoscalers", true),
      ResourceType("PodDisruptionBudget", "policy", "v1", "poddisruptionbudgets", true),
      ResourceType("ResourceQuota", "", "v1", "resourcequotas", true),
      ResourceType("LimitRange", "", "v1", "limitranges", true),
    )

  private val byKind = builtIn.associateBy { it.kind }

  fun forKind(kind: String): ResourceType? = byKind[kind]

  /** The built-in kind [word] names, in any case or by its plural (`Pod`, `pod`, `pods`). */
  fun forWord(word: String): ResourceType? = word.lowercase().let { w -> builtIn.firstOrNull { it.kind.lowercase() == w || it.plural == w } }

  /** The kinds the search index covers. */
  val searchable: List<ResourceType> = builtIn.filter { it.kind !in setOf("ReplicaSet", "ServiceAccount", "PersistentVolume", "ResourceQuota", "LimitRange") }

  /** The built-in kinds the search index holds: those Search lists, and the ReplicaSets it follows owners through. */
  val indexed: Set<String> = searchable.mapTo(HashSet()) { it.kind } + "ReplicaSet"

  /**
   * The kinds of integrations the search index covers too, read at the version Lookout knows
   * that the cluster serves, and left out where it serves none: the objects of the integrations
   * Now follows, so a name it shows is found.
   */
  val integrationSearchable: List<ResourceType> by lazy { IntegrationModules.searched }
}

/**
 * An object as YAML for reading, written by [YamlWrite] as the editor's text is. Secret values are
 * replaced, never shown: its data, and the copy of it `kubectl apply` leaves in an annotation. So
 * are the credentials other kinds may hold in clear ([InlineCredentials]).
 */
object YamlView {

  /**
   * [redact] is off only for a Secret whose values the caller replaced already, and for the
   * YAML a person asked to see whole behind Show ([casa.nerds.lookout.page.PageModel.maskedYaml]). What field
   * managers recorded of the object (`metadata.managedFields`) is left out, as `kubectl get -o
   * yaml` leaves it out. A credential that [before], the object before a change, does not hold
   * reads [HIDDEN_NEW].
   */
  fun render(obj: JsonObject, redact: Boolean = true, before: JsonObject = obj): String {
    val kind = (obj["kind"] as? JsonPrimitive)?.contentOrNull
    val shown =
      when {
        !redact -> obj
        kind == "Secret" -> LoginWords.hidden(redactSecret(obj), before, HIDDEN_NEW)
        InlineCredentials.holds(obj) -> LoginWords.hidden(InlineCredentials.replaced(obj) { path, value -> JsonPrimitive(InlineCredentials.word(before, path, value) ?: HIDDEN_NEW) }, before, HIDDEN_NEW)
        else -> LoginWords.hidden(obj, before, HIDDEN_NEW)
      }
    val metadata = shown["metadata"] as? JsonObject
    return YamlWrite.text(if (metadata != null && "managedFields" in metadata) JsonObject(shown + ("metadata" to JsonObject(metadata - "managedFields"))) else shown)
  }

  /** Whether [render] hides what a person may ask to see whole; the values of a Secret show on its page only. */
  fun hides(obj: JsonObject): Boolean = InlineCredentials.holds(obj) || (!ObjectEdits.secret(obj) && LoginWords.paths(obj).isNotEmpty())

  /** [obj] as YAML with every key and value as it is: for a tree that is no Kubernetes object (the values a release is installed with). */
  fun plain(obj: JsonObject): String = YamlWrite.text(obj)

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

  /** Whether the last-applied annotation of [obj] holds the word written in its place, or in place of a login in it, not the manifest that was sent. */
  fun appliedHidden(obj: JsonObject): Boolean = obj.text("metadata", "annotations", LAST_APPLIED)?.let { it == HIDDEN || LoginWords.isIn(it) } == true

  /** [obj] without a last-applied annotation that has that word ([appliedHidden]), copied from a text shown here: `kubectl apply` fails on it. */
  fun withoutHiddenApplied(obj: JsonObject): JsonObject {
    if (!appliedHidden(obj)) return obj
    val metadata = obj["metadata"] as JsonObject
    val annotations = JsonObject(metadata["annotations"] as JsonObject - LAST_APPLIED)
    return JsonObject(obj + ("metadata" to JsonObject(if (annotations.isEmpty()) metadata - "annotations" else metadata + ("annotations" to annotations))))
  }

  const val HIDDEN = Logins.HIDDEN
  const val HIDDEN_NEW = "<hidden, new value>"
  const val LAST_APPLIED = "kubectl.kubernetes.io/last-applied-configuration"
}
