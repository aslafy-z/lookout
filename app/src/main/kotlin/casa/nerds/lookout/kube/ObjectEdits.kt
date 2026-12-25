package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.page.Packing
import casa.nerds.lookout.text.Expressions
import casa.nerds.lookout.text.Logins
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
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

  /** The request, or the [limit], of [resource] (`cpu` or `memory`) of [container], in a workload's pod template or in a running pod. */
  data class Resources(val container: String, val resource: String, val limit: Boolean, val quantity: String?) : ObjectEdit

  /** The [value], as text, of the key [key] of the `data` of a ConfigMap or a Secret; a Secret's is sent in base64. */
  data class Data(val key: String, val value: String?) : ObjectEdit {
    /** Without the value, which may be a Secret's. */
    override fun toString() = "Data(key=$key)"
  }

  /** The [value] of [field] of `spec`, as its form holds it: `true` or `false`, a whole number, or the text itself. */
  data class Field(val field: SchemaField, val value: String?) : ObjectEdit

  /** The storage a PersistentVolumeClaim asks for, `spec.resources.requests.storage`, set to [quantity]. */
  data class Size(val quantity: String) : ObjectEdit
}

/**
 * The targeted edits: which apply to a kind, what an object holds to prefill them, what is
 * refused and why, and the patch each one sends. Bodies are built here, apart from the sending,
 * so they can be read and tested.
 */
object ObjectEdits {

  enum class Kind {
    SIZE,
    IMAGE,
    ENV,
    RESOURCES,
    DATA,
    FIELD,
    LABEL,
    ANNOTATION,
  }

  /** An environment variable as the pod template holds it: a plain [value], or a reference described by [source]. */
  data class EnvVar(val name: String, val value: String?, val source: Txt?)

  /** What the edits of a container start from. [resources] is keyed `requests.cpu`, `limits.memory`. */
  data class Container(val name: String, val image: String, val env: List<EnvVar>, val resources: Map<String, String>)

  /**
   * A patch body and what it is: a strategic merge patch, a JSON Patch ([json]), or a JSON merge
   * patch otherwise. [shown] is the body as the confirmation shows it: the same, but for the
   * values of a Secret and the credentials of any object.
   */
  data class Patch(val body: String, val strategic: Boolean, val json: Boolean = false, val shown: String = Logins.hidden(body))

  /**
   * What the page read to edit from: the object [obj] at [path] and the
   * edits its kind takes. [type] is where the schema of its kind is read for [Kind.FIELD], and
   * [taken] the fields of `spec` an action of the page changes already.
   */
  data class Source(
    val path: String,
    val obj: JsonObject,
    val kinds: List<Kind>,
    val type: ResourceType? = null,
    val taken: Set<String> = emptySet(),
    /** For a PersistentVolumeClaim, whether its StorageClass lets it grow. */
    val expansion: Expansion? = null,
    /** For a claim that a StatefulSet made with others, more room for them all. */
    val ofSet: SetClaims.Grow? = null,
  )

  /**
   * Whether a claim of [storageClass] may be given more room: [allowed] is the class's
   * `allowVolumeExpansion`, null when the class could not be read (the dry run then tells).
   * [storageClass] is null or empty for a claim bound to a volume made by hand.
   */
  data class Expansion(val storageClass: String?, val allowed: Boolean?)

  /** Why a claim cannot be given more room at all, whatever the size: null when it may be. */
  fun sizeBlocked(expansion: Expansion?): Txt? =
    when {
      expansion == null -> null
      expansion.storageClass.isNullOrEmpty() -> txt(R.string.edit_size_no_class)
      expansion.allowed == false -> txt(R.string.edit_size_not_allowed, expansion.storageClass)
      else -> null
    }

  /** Why the requests and limits of [obj], a pod, cannot be changed at all, whatever they are: null when they may be, and for any other kind. */
  fun resizeBlocked(obj: JsonObject): Txt? =
    when {
      !pod(obj) -> null
      obj.text("status", "phase") in ENDED -> txt(R.string.edit_resize_ended)
      obj.at("metadata", "annotations", "kubernetes.io/config.mirror") != null -> txt(R.string.edit_resize_static)
      obj.text("status", "qosClass") == "BestEffort" -> txt(R.string.edit_resize_none)
      obj.text("spec", "os", "name") == "windows" -> txt(R.string.edit_resize_windows)
      // A kubelet that can change them writes what each running container has.
      obj.list("status", "containerStatuses").any { it.at("state", "running") != null && it.at("resources") == null } -> txt(R.string.edit_resize_node)
      else -> null
    }

  /** Whether the request and the limit of [obj] change together: a pod of the class Guaranteed has them equal, and keeps its class as long as it runs. */
  fun together(obj: JsonObject): Boolean = pod(obj) && obj.text("status", "qosClass") == "Guaranteed"

  /** That [edit] restarts its container in [obj], a pod whose `resizePolicy` asks for it; null when it runs on. */
  fun restart(obj: JsonObject, edit: ObjectEdit): Txt? =
    if (edit is ObjectEdit.Resources && pod(obj) && container(obj, edit.container).list("resizePolicy").any { it.text("resourceName") == edit.resource && it.text("restartPolicy") == "RestartContainer" })
      txt(R.string.write_edit_resize_restarts, edit.container)
    else null

  fun pod(obj: JsonObject): Boolean = obj.text("apiVersion") == "v1" && obj.text("kind") == "Pod"

  /** The storage [obj], a claim, asks for now. */
  fun size(obj: JsonObject): String? = obj.text("spec", "resources", "requests", "storage")

  /** The sizes offered to [obj], a claim: over what its volume has while it grows, else over what it asks for. */
  fun sizes(obj: JsonObject): List<String> = (ClaimGrowth.of(obj)?.from ?: size(obj))?.let(VolumeSizes::larger).orEmpty() - size(obj).orEmpty()

  /**
   * The edits that apply to an object of [kind] in [group]: the pod template ones on the
   * workloads that roll one out, the requests and limits of a running pod where the cluster
   * takes them ([resizes]), a key of the data of a ConfigMap or a Secret, the plain fields of
   * `spec` where a schema is read for them ([schemaRead]), labels and annotations on anything.
   */
  fun kinds(group: String, kind: String, resizes: Boolean = false): List<Kind> =
    (if (group.isEmpty() && kind == "PersistentVolumeClaim") listOf(Kind.SIZE) else emptyList()) +
      (if (group == "apps" && kind in KubeWrites.RESTARTABLE) listOf(Kind.IMAGE, Kind.ENV, Kind.RESOURCES) else emptyList()) +
      (if (group.isEmpty() && kind == "Pod" && resizes) listOf(Kind.RESOURCES) else emptyList()) +
      (if (group.isEmpty() && kind in WITH_DATA) listOf(Kind.DATA) else emptyList()) +
      (if (schemaRead(group)) listOf(Kind.FIELD) else emptyList()) +
      listOf(Kind.LABEL, Kind.ANNOTATION)

  /**
   * Whether the plain fields of `spec` are offered for the kinds of [group]: every group but the
   * core one, whose kinds have no `spec` (ConfigMap, Secret) or one that is set at creation (Pod,
   * PersistentVolumeClaim) or changed by an action (Node).
   */
  fun schemaRead(group: String): Boolean = group.isNotEmpty()

  /**
   * The keys of the `data` of a ConfigMap or a Secret with their values as text, a Secret's
   * decoded. A Secret value that is not text is null: it is not edited here.
   */
  fun data(obj: JsonObject): Map<String, String?> {
    val secret = secret(obj)
    return (obj.at("data") as? JsonObject).orEmpty().mapValues { (_, v) ->
      val text = (v as? JsonPrimitive)?.contentOrNull.orEmpty()
      if (secret) decoded(text) else text
    }
  }

  /**
   * Too long for a field, or compressed: such a value is not put in a field to edit (a Helm
   * release in a Secret runs to hundreds of kilobytes on one line and stalls its layout). The
   * edit sheet shows its start; once cleared, a new value replaces it whole.
   */
  fun tooLong(text: String): Boolean = text.length > KeyValue.SHOW_CHARS || Packing.ofBase64(text) != null

  /** Whether the object holds a string too long to edit as YAML ([tooLong] by its length). */
  fun tooLongForYaml(obj: JsonElement): Boolean =
    when (obj) {
      is JsonObject -> obj.values.any(::tooLongForYaml)
      is JsonArray -> obj.any(::tooLongForYaml)
      is JsonPrimitive -> obj.isString && obj.content.lineSequence().any { it.length > KeyValue.SHOW_CHARS }
    }

  /** [text] as a Secret holds it: its UTF-8 bytes in base64. */
  fun encoded(text: String): String = Base64.getEncoder().encodeToString(text.toByteArray())

  /** The text a Secret value holds, or null when its bytes are not text (or not base64 at all). */
  fun decoded(base64: String): String? {
    val bytes = runCatching { Base64.getDecoder().decode(base64) }.getOrNull() ?: return null
    return runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()?.takeIf { s -> s.none { it.isISOControl() && it !in "\n\r\t" } }
  }

  /** The containers of a workload's pod template, or of a pod, the main ones first, then the init containers: in a pod those that run beside the main ones. */
  fun containers(obj: JsonObject): List<Container> =
    LISTS.flatMap { list ->
      podSpec(obj).list(list).mapNotNull { c ->
        val name = c.text("name") ?: return@mapNotNull null
        if (list == INIT && pod(obj) && c.text("restartPolicy") != "Always") return@mapNotNull null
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

  /**
   * The annotations a form starts from. The copy of its last applied manifest that a Secret, or a
   * kind with credentials in clear ([InlineCredentials]), keeps holds them too and is left out, as is
   * one with the login of an address.
   */
  fun annotations(obj: JsonObject): Map<String, String> = strings(obj.at("metadata", "annotations")).let { if (secret(obj) || InlineCredentials.holds(obj) || it[YamlView.LAST_APPLIED]?.let(Logins::isIn) == true) it - YamlView.LAST_APPLIED else it }

  /** Why [edit] is not made on [obj], in words for the person; null when it can be sent. */
  fun refusal(obj: JsonObject, edit: ObjectEdit): Txt? =
    when (edit) {
      is ObjectEdit.Image -> {
        val c = containers(obj).firstOrNull { it.name == edit.container }
        when {
          c == null -> noContainer(edit.container)
          edit.image.isBlank() -> txt(R.string.edit_refused_image_blank)
          edit.image.any { it.isWhitespace() } -> txt(R.string.edit_refused_image_space)
          edit.image == c.image -> txt(R.string.edit_refused_image_same, c.name)
          else -> null
        }
      }
      is ObjectEdit.Env -> {
        val c = containers(obj).firstOrNull { it.name == edit.container }
        val now = c?.env?.firstOrNull { it.name == edit.variable }
        when {
          c == null -> noContainer(edit.container)
          edit.variable.isBlank() -> txt(R.string.edit_refused_variable_blank)
          edit.variable.any { it.isWhitespace() || it == '=' } -> txt(R.string.edit_refused_variable_name)
          now?.source != null -> txt(R.string.edit_refused_variable_reference, edit.variable, now.source)
          edit.value == null && now == null -> txt(R.string.edit_refused_variable_absent, c.name, edit.variable)
          edit.value != null && now?.value == edit.value -> txt(R.string.edit_refused_same_value, edit.variable)
          else -> null
        }
      }
      is ObjectEdit.Meta -> {
        val now = (if (edit.annotation) annotations(obj) else labels(obj))[edit.key]
        val prefix = edit.key.substringBefore('/', "")
        val name = edit.key.substringAfter('/')
        when {
          edit.key.isBlank() -> txt(if (edit.annotation) R.string.edit_refused_annotation_key_blank else R.string.edit_refused_label_key_blank)
          systemOwned(edit.key) -> txt(R.string.edit_refused_system_key, edit.key, prefix)
          !NAME.matches(name) || name.length > NAME_MAX || ('/' in edit.key && !DNS.matches(prefix)) -> txt(R.string.edit_refused_key_invalid, edit.key)
          edit.value == null && now == null -> txt(if (edit.annotation) R.string.edit_refused_annotation_absent else R.string.edit_refused_label_absent, edit.key)
          edit.value != null && now == edit.value -> txt(R.string.edit_refused_same_value, edit.key)
          edit.value != null && !edit.annotation && edit.value.isNotEmpty() && (!NAME.matches(edit.value) || edit.value.length > NAME_MAX) -> txt(R.string.edit_refused_label_value)
          else -> null
        }
      }
      is ObjectEdit.Data -> {
        val now = data(obj)
        when {
          obj.at("immutable") == JsonPrimitive(true) -> txt(R.string.edit_refused_immutable)
          edit.key.isBlank() -> txt(R.string.edit_refused_data_key_blank)
          !DATA_KEY.matches(edit.key) || edit.key.length > DATA_KEY_MAX -> txt(R.string.edit_refused_data_key_invalid, edit.key)
          edit.key in (obj.at("binaryData") as? JsonObject).orEmpty() || (edit.key in now && now[edit.key] == null && edit.value != null) -> txt(R.string.edit_refused_data_binary, edit.key)
          edit.value == null && edit.key !in now -> txt(R.string.edit_refused_data_absent, edit.key)
          edit.value != null && now[edit.key] == edit.value -> txt(R.string.edit_refused_same_value, edit.key)
          else -> null
        }
      }
      is ObjectEdit.Field -> {
        val f = edit.field
        val now = SchemaFields.value(obj, f)
        val number = edit.value?.trim()?.toLongOrNull()
        when {
          edit.value == null && now == null -> txt(R.string.edit_refused_field_absent, f.name)
          edit.value == null && f.required -> txt(R.string.edit_refused_field_required, f.name)
          edit.value == null -> null
          f.type == SchemaField.Type.BOOLEAN && edit.value !in BOOLEANS -> txt(R.string.edit_refused_field_boolean, f.name)
          f.type == SchemaField.Type.CHOICE && edit.value !in f.choices -> txt(R.string.edit_refused_field_choice, f.name)
          f.type == SchemaField.Type.INTEGER && number == null -> txt(R.string.edit_refused_field_integer)
          f.type == SchemaField.Type.INTEGER && f.minimum != null && number!! < f.minimum -> txt(R.string.edit_refused_field_minimum, f.name, f.minimum)
          f.type == SchemaField.Type.INTEGER && f.maximum != null && number!! > f.maximum -> txt(R.string.edit_refused_field_maximum, f.name, f.maximum)
          f.type == SchemaField.Type.TEXT && edit.value.isEmpty() -> txt(R.string.edit_refused_field_blank)
          f.type == SchemaField.Type.TEXT && f.pattern != null && Expressions.of(f.pattern)?.matcher(edit.value)?.find() == false -> txt(R.string.edit_refused_field_pattern, f.name, f.pattern)
          (if (f.type == SchemaField.Type.INTEGER) number.toString() else edit.value) == now -> txt(R.string.edit_refused_same_value, f.name)
          else -> null
        }
      }
      is ObjectEdit.Size -> {
        val now = size(obj)
        val asked = edit.quantity.takeIf { QUANTITY.matches(it) }?.let(NodeUsageParse::bytes)
        val held = now?.let(NodeUsageParse::bytes)
        // Until the volume has grown, the claim may ask for less than it does, but for more than it has.
        val has = ClaimGrowth.of(obj)?.from
        when {
          obj.text("status", "phase") != "Bound" -> txt(R.string.edit_refused_size_unbound)
          asked == null -> txt(R.string.edit_refused_size_quantity, edit.quantity)
          held != null && asked == held -> txt(R.string.edit_refused_size_same, now)
          has != null -> txt(R.string.edit_refused_size_has, has).takeIf { asked <= (NodeUsageParse.bytes(has) ?: 0.0) }
          held != null && asked < held -> txt(R.string.edit_refused_size_smaller, now)
          else -> null
        }
      }
      is ObjectEdit.Resources -> {
        val c = containers(obj).firstOrNull { it.name == edit.container }
        val part = if (edit.limit) "limits" else "requests"
        val now = c?.resources?.get("$part.${edit.resource}")
        when {
          c == null -> noContainer(edit.container)
          edit.resource !in RESOURCES -> txt(R.string.edit_refused_resource)
          edit.quantity == null && pod(obj) -> txt(R.string.edit_refused_resize_remove)
          edit.quantity == null && now == null -> txt(if (edit.limit) R.string.edit_refused_limit_absent else R.string.edit_refused_request_absent, c.name, edit.resource)
          edit.quantity != null && !QUANTITY.matches(edit.quantity) -> txt(R.string.edit_refused_quantity, edit.quantity)
          edit.quantity != null && now == edit.quantity -> txt(if (edit.limit) R.string.edit_refused_limit_same else R.string.edit_refused_request_same, edit.resource, c.name, edit.quantity)
          else -> null
        }
      }
    }

  /**
   * A digest of what [obj] holds where [edit] writes, whatever the edit's own value; empty where
   * it holds nothing. A form keeps the one of the object it was filled from, and what it sends
   * too: another one on a later read means somebody else changed that same value.
   */
  fun mark(obj: JsonObject, edit: ObjectEdit): String {
    val held =
      when (edit) {
        is ObjectEdit.Image -> container(obj, edit.container)?.at("image")
        is ObjectEdit.Env -> (container(obj, edit.container)?.at("env") as? JsonArray)?.firstOrNull { it.text("name") == edit.variable }
        is ObjectEdit.Resources -> container(obj, edit.container)?.at("resources", if (edit.limit) "limits" else "requests", edit.resource)
        is ObjectEdit.Meta -> obj.at("metadata", if (edit.annotation) "annotations" else "labels", edit.key)
        is ObjectEdit.Data -> obj.at("data", edit.key) ?: obj.at("binaryData", edit.key)
        is ObjectEdit.Field -> obj.at("spec", edit.field.name)
        is ObjectEdit.Size -> obj.at("spec", "resources", "requests", "storage")
      }
    if (held == null || held is JsonNull) return ""
    return MessageDigest.getInstance("SHA-256").digest(held.toString().toByteArray()).joinToString("") { "%02x".format(it) }
  }

  /** Where [obj] holds its containers: a pod in its `spec`, a workload in its pod template. */
  private fun podSpec(obj: JsonObject): JsonElement? = if (pod(obj)) obj.at("spec") else obj.at("spec", "template", "spec")

  /** The container [name] of [obj], or of its pod template, as its manifest has it. */
  private fun container(obj: JsonObject, name: String): JsonElement? = LISTS.firstNotNullOfOrNull { l -> podSpec(obj).list(l).firstOrNull { it.text("name") == name } }

  /**
   * The patch that makes [edit] on [obj], the object as the cluster holds it now. Refused for a
   * reason [refusal] gives. The body carries the version of [obj], so the API server refuses it
   * if the object changes before the patch lands.
   *
   * Pod template edits are strategic merge patches: containers and their variables merge by
   * name, so the body names one container and one field. Labels and annotations are JSON merge
   * patches, which every kind takes, custom resources included. A key of the data and a field of
   * `spec` are the JSON Patch of [change], from [obj] to [obj] with the edit made.
   */
  fun patch(obj: JsonObject, edit: ObjectEdit): Patch {
    val resourceVersion = version(obj)
    refusal(obj, edit)?.let { throw TxtException(it) }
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
          putJsonObject("resources") {
            val parts = if (together(obj)) listOf("requests", "limits") else listOf(if (edit.limit) "limits" else "requests")
            parts.forEach { part -> putJsonObject(part) { put(edit.resource, edit.quantity?.let(::JsonPrimitive) ?: JsonNull) } }
          }
        }
      is ObjectEdit.Data, is ObjectEdit.Field -> change(obj, applied(obj, edit))
      // A merge patch, as a label is: the one field, with the version read.
      is ObjectEdit.Size ->
        Patch(
          buildJsonObject {
            putJsonObject("metadata") { put("resourceVersion", resourceVersion) }
            putJsonObject("spec") { putJsonObject("resources") { putJsonObject("requests") { put("storage", edit.quantity) } } }
          }.toString(),
          strategic = false,
        )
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
   * The JSON Patch that turns [now], the object as the cluster holds it, into [edited]: a `test`
   * that refuses it unless the object is still at the version of [now], then one operation per
   * field that differs ([JsonPatch.diff]), a list item by its index. What the API server owns
   * ([YamlEdit.clean]) is compared on neither side, so it is never sent. A JSON Patch was chosen
   * over a JSON merge patch, which every kind takes too: a merge patch sends a list whole to
   * change one item of it and cannot set a field to null, which it reads as a removal. Refused
   * when nothing differs.
   */
  fun change(now: JsonObject, edited: JsonObject): Patch {
    val version = version(now)
    val ops = JsonPatch.diff(YamlEdit.clean(now), YamlEdit.clean(edited))
    if (ops.isEmpty()) throw TxtException(txt(R.string.edit_refused_no_change))
    val all = listOf(JsonPatch.test(listOf("metadata", "resourceVersion"), JsonPrimitive(version))) + ops
    val body = JsonPatch.body(all)
    val shown =
      when {
        secret(now) -> JsonPatch.body(JsonPatch.masked(all, SECRET_VALUES))
        InlineCredentials.holds(now) || InlineCredentials.holds(edited) -> JsonPatch.body(JsonPatch.masked(all, InlineCredentials.pointers(now) + InlineCredentials.pointers(edited)))
        else -> body
      }
    return Patch(body, strategic = false, json = true, shown = Logins.hidden(shown))
  }

  private fun version(obj: JsonObject): String = obj.text("metadata", "resourceVersion") ?: throw TxtException(txt(R.string.yaml_no_resource_version))

  /** [obj] with [edit] made, for the edits sent as the difference between the two. */
  private fun applied(obj: JsonObject, edit: ObjectEdit): JsonObject =
    when (edit) {
      is ObjectEdit.Data -> {
        val data = (obj["data"] as? JsonObject).orEmpty()
        JsonObject(obj + ("data" to JsonObject(if (edit.value == null) data - edit.key else data + (edit.key to JsonPrimitive(if (secret(obj)) encoded(edit.value) else edit.value)))))
      }
      is ObjectEdit.Field -> {
        val spec = (obj["spec"] as? JsonObject).orEmpty()
        val value =
          when (edit.field.type) {
            SchemaField.Type.BOOLEAN -> JsonPrimitive(edit.value == "true")
            SchemaField.Type.INTEGER -> JsonPrimitive(edit.value?.trim()?.toLongOrNull())
            SchemaField.Type.CHOICE, SchemaField.Type.TEXT -> JsonPrimitive(edit.value)
          }
        JsonObject(obj + ("spec" to JsonObject(if (edit.value == null) spec - edit.field.name else spec + (edit.field.name to value))))
      }
      else -> obj
    }

  fun secret(obj: JsonObject): Boolean = obj.text("apiVersion") == "v1" && obj.text("kind") == "Secret"

  /**
   * The object as the dry run returned it against the object now, as YAML lines. A Secret's
   * values stay hidden, and the counters every write moves ([COUNTERS]) are left out: they would
   * head every diff and say nothing about the edit.
   */
  fun diff(before: JsonObject, after: JsonObject): List<DiffLine> =
    if (secret(before)) LineDiff.of(YamlView.render(settled(hidden(before, before)), redact = false), YamlView.render(settled(hidden(after, before)), redact = false))
    else LineDiff.of(YamlView.render(settled(before)), YamlView.render(settled(after), before = settled(before)))

  /** The Secret [obj] with every value replaced by a word: [HIDDEN], or where it is not the value [before] holds [HIDDEN_NEW], [HIDDEN_EMPTY] for one with nothing in it. */
  private fun hidden(obj: JsonObject, before: JsonObject): JsonObject =
    JsonObject(
      YamlView.withoutApplied(obj).mapValues { (field, value) ->
        if (field in SECRET_VALUES && value is JsonObject) JsonObject(value.mapValues { (key, v) -> JsonPrimitive(if ((before[field] as? JsonObject)?.get(key) == v) HIDDEN else if ((v as? JsonPrimitive)?.contentOrNull.isNullOrEmpty()) HIDDEN_EMPTY else HIDDEN_NEW) }) else value
      }
    )

  private fun settled(obj: JsonObject): JsonObject = (obj["metadata"] as? JsonObject)?.let { JsonObject(obj + ("metadata" to JsonObject(it - COUNTERS))) } ?: obj

  /**
   * Whether [key] is under `kubernetes.io/` or `k8s.io/`, or a subdomain of either: the prefixes
   * reserved for Kubernetes itself. Those its reference of well-known keys gives to people to set
   * (the recommended labels, node roles, Pod Security levels) and those of the ingress
   * controllers stay editable.
   */
  fun systemOwned(key: String): Boolean {
    val prefix = key.substringBefore('/', "")
    if (prefix in USER_PREFIXES || key in USER_KEYS || prefix.endsWith(INGRESS)) return false
    return SYSTEM.any { prefix == it || prefix.endsWith(".$it") }
  }

  val CONFLICT: Txt = txt(R.string.edit_conflict)

  /** One container of the pod template, or of the pod [obj] is, in the list that holds it, with [field] set on it. */
  private fun template(obj: JsonObject, resourceVersion: String, container: String, field: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): Patch {
    val list = LISTS.first { l -> podSpec(obj).list(l).any { it.text("name") == container } }
    val spec = buildJsonObject {
      putJsonArray(list) {
        add(
          buildJsonObject {
            put("name", container)
            field()
          }
        )
      }
    }
    return Patch(
      buildJsonObject {
        putJsonObject("metadata") { put("resourceVersion", resourceVersion) }
        put("spec", if (pod(obj)) spec else buildJsonObject { putJsonObject("template") { put("spec", spec) } })
      }.toString(),
      strategic = true,
    )
  }

  private fun noContainer(name: String) = txt(R.string.edit_refused_no_container, name)

  /** What a `valueFrom` points to, named so the refusal says where the value lives. */
  private fun sourceOf(from: JsonObject): Txt =
    from.text("secretKeyRef", "name")?.let { txt(R.string.edit_source_secret, it) }
      ?: from.text("configMapKeyRef", "name")?.let { txt(R.string.edit_source_config_map, it) }
      ?: from.text("fieldRef", "fieldPath")?.let { txt(R.string.edit_source_field, it) }
      ?: from.text("resourceFieldRef", "resource")?.let { txt(R.string.edit_source_resource, it) }
      ?: txt(R.string.edit_source_reference)

  private fun strings(element: JsonElement?): Map<String, String> = (element as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }

  private val COUNTERS = setOf("generation", "resourceVersion")
  private val SECRET_VALUES = setOf("data", "stringData")
  private const val HIDDEN = YamlView.HIDDEN
  private const val HIDDEN_NEW = YamlView.HIDDEN_NEW
  private const val HIDDEN_EMPTY = "<empty>"
  private val WITH_DATA = setOf("ConfigMap", "Secret")
  private val BOOLEANS = setOf("true", "false")
  private const val DATA_KEY_MAX = 253
  internal val DATA_KEY = Regex("[-._a-zA-Z0-9]+")
  private const val INIT = "initContainers"
  private val LISTS = listOf("containers", INIT)
  private val ENDED = setOf("Succeeded", "Failed")
  private val SYSTEM = listOf("kubernetes.io", "k8s.io")
  private val USER_PREFIXES =
    setOf(
      "app.kubernetes.io",
      "cluster-autoscaler.kubernetes.io",
      "external-dns.alpha.kubernetes.io",
      "ingress.kubernetes.io",
      "ingressclass.kubernetes.io",
      "node-role.kubernetes.io",
      "pod-security.kubernetes.io",
      "service.beta.kubernetes.io",
      "storageclass.kubernetes.io",
    )

  /** Keys for people under a prefix whose other keys a component writes. */
  private val USER_KEYS =
    setOf(
      "controller.kubernetes.io/pod-deletion-cost",
      "kubectl.kubernetes.io/default-container",
      "kubernetes.io/change-cause",
      "kubernetes.io/description",
      "kubernetes.io/egress-bandwidth",
      "kubernetes.io/ingress-bandwidth",
      "kubernetes.io/ingress.class",
      "node.kubernetes.io/exclude-from-external-load-balancers",
      "service.kubernetes.io/topology-mode",
      "snapshot.storage.kubernetes.io/allow-volume-mode-change",
      "snapshot.storage.kubernetes.io/is-default-class",
      "topology.kubernetes.io/region",
      "topology.kubernetes.io/zone",
    )

  /** The end of the prefix of an ingress controller (`nginx.ingress.kubernetes.io`). */
  private const val INGRESS = ".ingress.kubernetes.io"
  val RESOURCES = listOf("cpu", "memory")
  private const val NAME_MAX = 63
  internal val NAME = Regex("[A-Za-z0-9]([-A-Za-z0-9_.]*[A-Za-z0-9])?")
  internal val DNS = Regex("[a-z0-9]([-a-z0-9]*[a-z0-9])?(\\.[a-z0-9]([-a-z0-9]*[a-z0-9])?)*")
  internal val QUANTITY = Regex("(\\d+(\\.\\d*)?|\\.\\d+)(m|k|M|G|T|P|E|Ki|Mi|Gi|Ti|Pi|Ei|[eE][+-]?\\d+)?")
}
