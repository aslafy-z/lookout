package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** One small change to one field of an object. A null value or quantity removes the field. */
sealed interface ObjectEdit {
  /** The image of [container] in a workload's pod template. */
  data class Image(val container: String, val image: String) : ObjectEdit

  /** The plain value of the environment variable [variable] of [container]. */
  data class Env(val container: String, val variable: String, val value: String?) : ObjectEdit

  /** A label of the object itself, or an [annotation]. */
  data class Meta(val annotation: Boolean, val key: String, val value: String?) : ObjectEdit

  /** The request, or the [limit], of [resource] (`cpu` or `memory`) of [container]. */
  data class Resources(val container: String, val resource: String, val limit: Boolean, val quantity: String?) : ObjectEdit
}

/**
 * The targeted edits: which apply to a kind, what an object holds to prefill them, what is
 * refused and why, and the patch each one sends. Bodies are built here, apart from the sending,
 * so they can be read and tested.
 */
object ObjectEdits {

  enum class Kind {
    IMAGE,
    ENV,
    RESOURCES,
    LABEL,
    ANNOTATION,
  }

  /** An environment variable as the pod template holds it: a plain [value], or a reference described by [source]. */
  data class EnvVar(val name: String, val value: String?, val source: String?)

  /** What the edits of a container start from. [resources] is keyed `requests.cpu`, `limits.memory`. */
  data class Container(val name: String, val image: String, val env: List<EnvVar>, val resources: Map<String, String>)

  /** A patch body and whether it is a strategic merge patch; a JSON merge patch otherwise. */
  data class Patch(val body: String, val strategic: Boolean)

  /** What the page read to edit from: the object [obj] at [path], the version it was at, and the edits its kind takes. */
  data class Source(val path: String, val resourceVersion: String, val obj: JsonObject, val kinds: List<Kind>)

  /** The edits that apply to an object of [kind] in [group]: the pod template ones on the workloads that roll one out, labels and annotations on anything. */
  fun kinds(group: String, kind: String): List<Kind> =
    (if (group == "apps" && kind in KubeWrites.RESTARTABLE) listOf(Kind.IMAGE, Kind.ENV, Kind.RESOURCES) else emptyList()) + listOf(Kind.LABEL, Kind.ANNOTATION)

  /** The containers of a workload's pod template, the main ones first, then the init containers. */
  fun containers(obj: JsonObject): List<Container> =
    LISTS.flatMap { list ->
      (obj.at("spec", "template", "spec", list) as? JsonArray).orEmpty().mapNotNull { c ->
        val name = c.text("name") ?: return@mapNotNull null
        val env =
          (c.at("env") as? JsonArray).orEmpty().mapNotNull { e ->
            val variable = e.text("name") ?: return@mapNotNull null
            val from = e.at("valueFrom") as? JsonObject
            EnvVar(variable, if (from == null) e.text("value").orEmpty() else null, from?.let(::sourceOf))
          }
        val resources =
          listOf("requests", "limits").flatMap { part -> (c.at("resources", part) as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { "$part.$k" to it } } }.toMap()
        Container(name, c.text("image").orEmpty(), env, resources)
      }
    }

  fun labels(obj: JsonObject): Map<String, String> = strings(obj.at("metadata", "labels"))

  fun annotations(obj: JsonObject): Map<String, String> = strings(obj.at("metadata", "annotations"))

  /** Why [edit] is not made on [obj], in words for the person; null when it can be sent. */
  fun refusal(obj: JsonObject, edit: ObjectEdit): String? =
    when (edit) {
      is ObjectEdit.Image -> {
        val c = containers(obj).firstOrNull { it.name == edit.container }
        when {
          c == null -> noContainer(edit.container)
          edit.image.isBlank() -> "Type the image to run."
          edit.image.any { it.isWhitespace() } -> "An image reference has no space in it."
          edit.image == c.image -> "${c.name} already runs this image."
          else -> null
        }
      }
      is ObjectEdit.Env -> {
        val c = containers(obj).firstOrNull { it.name == edit.container }
        val now = c?.env?.firstOrNull { it.name == edit.variable }
        when {
          c == null -> noContainer(edit.container)
          edit.variable.isBlank() -> "Type the name of the variable."
          edit.variable.any { it.isWhitespace() || it == '=' } -> "A variable name has no space and no = in it."
          now?.source != null -> "${edit.variable} takes its value from ${now.source} (valueFrom), not from a value written here. Lookout does not edit references: change what it points to, or the manifest."
          edit.value == null && now == null -> "${c.name} has no variable ${edit.variable} to remove."
          edit.value != null && now?.value == edit.value -> "${edit.variable} already has this value."
          else -> null
        }
      }
      is ObjectEdit.Meta -> {
        val what = if (edit.annotation) "annotation" else "label"
        val now = (if (edit.annotation) annotations(obj) else labels(obj))[edit.key]
        val prefix = edit.key.substringBefore('/', "")
        val name = edit.key.substringAfter('/')
        when {
          edit.key.isBlank() -> "Type the key of the $what."
          systemOwned(edit.key) -> "${edit.key} is under $prefix/, a prefix Kubernetes and its components own: they write it and act on it. Lookout does not change it."
          !NAME.matches(name) || name.length > NAME_MAX || ('/' in edit.key && !DNS.matches(prefix)) ->
            "${edit.key} is not a valid key: an optional DNS prefix and a slash, then at most 63 letters, digits, - _ or . that start and end with a letter or digit."
          edit.value == null && now == null -> "This object has no $what ${edit.key} to remove."
          edit.value != null && now == edit.value -> "${edit.key} already has this value."
          edit.value != null && !edit.annotation && edit.value.isNotEmpty() && (!NAME.matches(edit.value) || edit.value.length > NAME_MAX) ->
            "A label value is at most 63 letters, digits, - _ or . that start and end with a letter or digit."
          else -> null
        }
      }
      is ObjectEdit.Resources -> {
        val c = containers(obj).firstOrNull { it.name == edit.container }
        val part = if (edit.limit) "limits" else "requests"
        val now = c?.resources?.get("$part.${edit.resource}")
        val word = "${edit.resource} ${if (edit.limit) "limit" else "request"}"
        when {
          c == null -> noContainer(edit.container)
          edit.resource !in RESOURCES -> "Only cpu and memory are edited here."
          edit.quantity == null && now == null -> "${c.name} has no $word to remove."
          edit.quantity != null && !QUANTITY.matches(edit.quantity) -> "${edit.quantity} is not a quantity. Write it as 250m or 0.5 for CPU, 128Mi or 1Gi for memory."
          edit.quantity != null && now == edit.quantity -> "The $word of ${c.name} is already ${edit.quantity}."
          else -> null
        }
      }
    }

  /**
   * The patch that makes [edit] on [obj], the object as the cluster holds it now. Refused when
   * [obj] is not at [resourceVersion] any more, the version the page read, or for a reason
   * [refusal] gives. The body carries that version, so the API server refuses it too if the
   * object changes before the patch lands.
   *
   * Pod template edits are strategic merge patches: containers and their variables merge by
   * name, so the body names one container and one field. Labels and annotations are JSON merge
   * patches, which every kind takes, custom resources included.
   */
  fun patch(obj: JsonObject, edit: ObjectEdit, resourceVersion: String): Patch {
    check(obj.text("metadata", "resourceVersion") == resourceVersion) { CONFLICT }
    refusal(obj, edit)?.let { error(it) }
    return when (edit) {
      is ObjectEdit.Image -> template(obj, resourceVersion, edit.container) { put("image", edit.image) }
      is ObjectEdit.Env ->
        template(obj, resourceVersion, edit.container) {
          putJsonArray("env") {
            add(
              buildJsonObject {
                put("name", edit.variable)
                if (edit.value == null) put("\$patch", "delete") else put("value", edit.value)
              }
            )
          }
        }
      is ObjectEdit.Resources ->
        template(obj, resourceVersion, edit.container) {
          putJsonObject("resources") { putJsonObject(if (edit.limit) "limits" else "requests") { put(edit.resource, edit.quantity?.let(::JsonPrimitive) ?: JsonNull) } }
        }
      is ObjectEdit.Meta ->
        Patch(
          buildJsonObject {
            putJsonObject("metadata") {
              put("resourceVersion", resourceVersion)
              putJsonObject(if (edit.annotation) "annotations" else "labels") { put(edit.key, edit.value?.let(::JsonPrimitive) ?: JsonNull) }
            }
          }.toString(),
          strategic = false,
        )
    }
  }

  /**
   * The object as the dry run returned it against the object now, as YAML lines. A Secret's
   * values stay hidden, and the counters every write moves ([COUNTERS]) are left out: they would
   * head every diff and say nothing about the edit.
   */
  fun diff(before: JsonObject, after: JsonObject): List<DiffLine> = LineDiff.of(YamlView.render(settled(before)), YamlView.render(settled(after)))

  private fun settled(obj: JsonObject): JsonObject = (obj["metadata"] as? JsonObject)?.let { JsonObject(obj + ("metadata" to JsonObject(it - COUNTERS))) } ?: obj

  /**
   * Whether [key] is under `kubernetes.io/` or `k8s.io/`, or a subdomain of either: the prefixes
   * reserved for Kubernetes itself. The recommended labels (`app.kubernetes.io/`) and node roles
   * (`node-role.kubernetes.io/`) are meant for people and tools to set, so they stay editable.
   */
  fun systemOwned(key: String): Boolean {
    val prefix = key.substringBefore('/', "")
    if (prefix in USER_PREFIXES) return false
    return SYSTEM.any { prefix == it || prefix.endsWith(".$it") }
  }

  const val CONFLICT = "This object changed since the page read it, so nothing was sent. Close this, look at it again, then redo the edit."

  /** One container of the pod template, in the list that holds it, with [field] set on it. */
  private fun template(obj: JsonObject, resourceVersion: String, container: String, field: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): Patch {
    val list = LISTS.first { l -> (obj.at("spec", "template", "spec", l) as? JsonArray).orEmpty().any { it.text("name") == container } }
    return Patch(
      buildJsonObject {
        putJsonObject("metadata") { put("resourceVersion", resourceVersion) }
        putJsonObject("spec") {
          putJsonObject("template") {
            putJsonObject("spec") {
              putJsonArray(list) {
                add(
                  buildJsonObject {
                    put("name", container)
                    field()
                  }
                )
              }
            }
          }
        }
      }.toString(),
      strategic = true,
    )
  }

  private fun noContainer(name: String) = "This object has no container $name any more."

  /** What a `valueFrom` points to, named so the refusal says where the value lives. */
  private fun sourceOf(from: JsonObject): String =
    from.text("secretKeyRef", "name")?.let { "the Secret $it" }
      ?: from.text("configMapKeyRef", "name")?.let { "the ConfigMap $it" }
      ?: from.text("fieldRef", "fieldPath")?.let { "the pod's field $it" }
      ?: from.text("resourceFieldRef", "resource")?.let { "the container's $it" }
      ?: "a reference"

  private fun strings(element: JsonElement?): Map<String, String> = (element as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

  private val COUNTERS = setOf("generation", "resourceVersion")
  private val LISTS = listOf("containers", "initContainers")
  private val SYSTEM = listOf("kubernetes.io", "k8s.io")
  private val USER_PREFIXES = setOf("app.kubernetes.io", "node-role.kubernetes.io")
  val RESOURCES = listOf("cpu", "memory")
  private const val NAME_MAX = 63
  private val NAME = Regex("[A-Za-z0-9]([-A-Za-z0-9_.]*[A-Za-z0-9])?")
  private val DNS = Regex("[a-z0-9]([-a-z0-9]*[a-z0-9])?(\\.[a-z0-9]([-a-z0-9]*[a-z0-9])?)*")
  private val QUANTITY = Regex("(\\d+(\\.\\d*)?|\\.\\d+)(m|k|M|G|T|P|E|Ki|Mi|Gi|Ti|Pi|Ei|[eE][+-]?\\d+)?")
}
